package com.infinity.core

import android.app.Notification
import android.app.PendingIntent
import android.app.ActivityOptions
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

data class InfinityNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val message: String,
    val timestamp: Long,
    val ongoing: Boolean,
    val clearable: Boolean,
    val contentIntent: PendingIntent?,
    val isRead: Boolean = false
)

private const val MAX_NOTIFICATIONS = 100

object InfinityNotificationStore {

    val notifications = mutableStateListOf<InfinityNotification>()
    val accessEnabled = mutableStateOf(false)
    val accessGranted = mutableStateOf(false)
    private const val HISTORY_PREFS = "infinity_notification_history"
    private const val HISTORY_KEY = "feed_v1"
    @Volatile private var historyPreferences: SharedPreferences? = null
    @Volatile private var initialized = false

    /** Restore bounded notification metadata once per process; PendingIntents are never serialized. */
    @Synchronized
    internal fun initialize(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        historyPreferences = appContext.getSharedPreferences(HISTORY_PREFS, Context.MODE_PRIVATE)
        hideContent = appContext.getSharedPreferences("infinity_privacy", Context.MODE_PRIVATE)
            .getBoolean("hide_notification_content", true)
        val restored = runCatching {
            val array = JSONArray(historyPreferences?.getString(HISTORY_KEY, "[]") ?: "[]")
            buildList {
                for (index in 0 until minOf(array.length(), MAX_NOTIFICATIONS)) {
                    val item = array.optJSONObject(index) ?: continue
                    val key = item.optString("key").takeIf { it.isNotBlank() } ?: continue
                    val title = if (hideContent) "" else infinityNotificationTitle(item.optString("title"))
                    val message = if (hideContent) "" else infinityNotificationMessage(item.optString("message"))
                    add(
                        InfinityNotification(
                            key = key,
                            packageName = item.optString("packageName"),
                            appName = infinityNotificationAppNameOrFallback(item.optString("appName"), item.optString("packageName")),
                            title = title,
                            message = message,
                            timestamp = item.optLong("timestamp").coerceAtLeast(0L),
                            ongoing = item.optBoolean("ongoing"),
                            clearable = item.optBoolean("clearable", true),
                            contentIntent = null,
                            isRead = item.optBoolean("isRead")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        notifications.clear()
        notifications.addAll(restored)
        initialized = true
    }

    private fun persistHistory() {
        val prefs = historyPreferences ?: return
        val array = JSONArray()
        notifications.take(MAX_NOTIFICATIONS).forEach { item ->
            array.put(
                JSONObject()
                    .put("key", item.key)
                    .put("packageName", item.packageName)
                    .put("appName", item.appName)
                    .put("title", if (hideContent) "" else item.title)
                    .put("message", if (hideContent) "" else item.message)
                    .put("timestamp", item.timestamp)
                    .put("ongoing", item.ongoing)
                    .put("clearable", item.clearable)
                    .put("isRead", item.isRead)
            )
        }
        prefs.edit().putString(HISTORY_KEY, array.toString()).apply()
    }

    internal fun refreshAccess(context: Context) {
        initialize(context)
        val wasGranted = accessGranted.value
        val enabledListeners = android.provider.Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()

        accessGranted.value = enabledListeners.split(':').any { flattened ->
            android.content.ComponentName.unflattenFromString(flattened)
                ?.let { component ->
                    component.packageName == context.packageName &&
                        component.className == InfinityNotificationListener::class.java.name
                } == true
        }
        // Permission alone does not mean the listener is currently connected.
        accessEnabled.value = infinityNotificationAccessEnabled(
            granted = accessGranted.value,
            connected = service != null
        )
        // Clear only on an actual granted -> revoked transition. A clean install
        // with no listener permission must not erase local in-memory test/demo items.
        if (wasGranted && !accessGranted.value) {
            service = null
            clearAll()
        }
    }

    @Volatile
    internal var service: InfinityNotificationListener? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var hideContent = true

    internal fun setHideContent(enabled: Boolean) {
        // Flip the volatile gate before touching the feed so new notifications
        // are redacted immediately, including during a thread hop.
        hideContent = enabled
        if (enabled) {
            val redactExisting = Runnable {
                notifications.indices.forEach { index ->
                    val current = notifications[index]
                    if (current.title.isNotEmpty() || current.message.isNotEmpty()) {
                        notifications[index] = current.copy(title = "", message = "")
                    }
                }
                persistHistory()
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                redactExisting.run()
            } else {
                mainHandler.post(redactExisting)
            }
        }
    }

    internal fun update(notification: InfinityNotification) {
        val safeNotification = if (hideContent) {
            notification.copy(title = "", message = "")
        } else {
            notification
        }

        mainHandler.post {
            val bounded = infinityNotificationFeedUpdate(notifications.toList(), safeNotification, MAX_NOTIFICATIONS)
            notifications.clear()
            notifications.addAll(bounded)
            persistHistory()
        }
    }

    internal fun remove(key: String) {
        mainHandler.post {
            notifications.removeAll { it.key == key }
            persistHistory()
        }
    }

    internal fun markRead(key: String) {
        if (key.isBlank()) return
        mainHandler.post {
            notifications.indices.forEach { index ->
                if (notifications[index].key == key && !notifications[index].isRead) {
                    notifications[index] = notifications[index].copy(isRead = true)
                }
            }
            persistHistory()
        }
    }

    internal fun removeAllExcept(keysToKeep: Set<String>) {
        mainHandler.post {
            notifications.removeAll { it.key !in keysToKeep }
            persistHistory()
        }
    }

    internal fun connected(listener: InfinityNotificationListener) {
        initialize(listener)
        service = listener
        accessEnabled.value = true
    }

    internal fun disconnected() {
        service = null
        accessEnabled.value = false

        // A temporary listener disconnect is not a history deletion.
    }

    fun dismiss(key: String) {
        if (key.isBlank()) return

        // If Android has disconnected the listener (for example while the user
        // revokes access in Settings), do not leave a dead action in the feed.
        // Remove the local entry as a safe fallback; when connected, request the
        // real system dismissal and let onNotificationRemoved reconcile the feed.
        val activeService = service
        if (activeService != null) {
            activeService.dismissNotification(key)
        } else {
            remove(key)
        }
    }

    fun clearAll() {
        val clear = Runnable {
            notifications.clear()
            persistHistory()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) clear.run() else mainHandler.post(clear)
    }

    fun dismissAll() {
        val activeService = service
        if (activeService != null) activeService.dismissAllClearableNotifications() else clearAll()
    }

    fun open(notification: InfinityNotification) {
        markRead(notification.key)
        service?.openNotification(notification)
    }
}

class InfinityNotificationListener : NotificationListenerService() {

    internal fun dismissAllClearableNotifications() {
        val keep = mutableSetOf<String>()
        runCatching { activeNotifications.orEmpty().forEach { sbn ->
            if (!sbn.isClearable) {
                keep += sbn.key
            } else {
                try {
                    cancelNotification(sbn.key)
                } catch (_: Exception) {
                    keep += sbn.key
                }
            }
        } }.onFailure {
            // If Android cannot enumerate active notifications, preserve local history.
            keep += InfinityNotificationStore.notifications.map { it.key }
        }
        InfinityNotificationStore.removeAllExcept(keep)
    }

    internal fun dismissNotification(key: String) {
        try {
            if (key.isBlank()) return
            cancelNotification(key)
        } catch (error: Exception) {
            // Keep the INFINITY feed usable even if Android rejects the system
            // dismissal request; the Toast still makes the partial failure clear.
            InfinityNotificationStore.remove(key)
            val report = infinityGuardReport("Descartar notificación", error)
            android.widget.Toast.makeText(
                this,
                report.userMessage,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    internal fun openNotification(notification: InfinityNotification) {
        try {
            val pendingIntent = notification.contentIntent

            if (pendingIntent != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val options = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )

                    pendingIntent.send(
                        this,
                        0,
                        null,
                        null,
                        null,
                        null,
                        options.toBundle()
                    )
                } else {
                    pendingIntent.send()
                }

                return
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val report = infinityGuardReport("Abrir notificación", error)
            android.widget.Toast.makeText(
                this,
                report.userMessage,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }

        try {
            val launchIntent = packageManager
                .getLaunchIntentForPackage(notification.packageName)

            if (launchIntent != null) {
                launchIntent.addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                startActivity(launchIntent)
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val report = infinityGuardReport("Inicio de aplicación", error)
            android.widget.Toast.makeText(
                this,
                report.userMessage,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()

        InfinityNotificationStore.connected(this)

        activeNotifications?.forEach {
            publishNotification(it)
        }
    }

    override fun onListenerDisconnected() {
        InfinityNotificationStore.disconnected()
        super.onListenerDisconnected()

        // Android may temporarily detach the listener while Settings or the
        // notification subsystem is being reconfigured. Ask the OS to bind it
        // again only while the user-granted listener access is still present.
        InfinityNotificationStore.refreshAccess(this)
        if (InfinityNotificationStore.accessGranted.value) {
            runCatching {
                NotificationListenerService.requestRebind(
                    android.content.ComponentName(
                        this,
                        InfinityNotificationListener::class.java
                    )
                )
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        publishNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        InfinityNotificationStore.remove(sbn.key)
    }

    private fun publishNotification(sbn: StatusBarNotification) {
        try {
            val notification = sbn.notification ?: return
            val extras = notification.extras

            val rawTitle = extras
                .getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()

            val rawMessage = (
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
            )?.toString()

            val hideContent = getSharedPreferences(
                "infinity_privacy",
                Context.MODE_PRIVATE
            ).getBoolean("hide_notification_content", true)

            InfinityNotificationStore.setHideContent(hideContent)
            val content = infinityNotificationContent(rawTitle, rawMessage, hideContent)

            val appName = try {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(sbn.packageName, 0)
                ).toString().let { label ->
                    infinityNotificationAppNameOrFallback(label, sbn.packageName)
                }
            } catch (_: Exception) {
                infinityNotificationAppNameOrFallback(null, sbn.packageName)
            }

            InfinityNotificationStore.update(
                InfinityNotification(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    appName = appName,
                    title = content.first,
                    message = content.second,
                    timestamp = sbn.postTime,
                    ongoing = notification.flags and
                        Notification.FLAG_ONGOING_EVENT != 0,
                    clearable = sbn.isClearable,
                    contentIntent = notification.contentIntent
                )
            )
        } catch (_: Exception) {
            // Ignorar notificaciones defectuosas sin cerrar INFINITY.
        }
    }
}
