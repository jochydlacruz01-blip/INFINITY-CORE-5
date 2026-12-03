package com.infinity.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class InfinityWeatherSnapshot(
    val temperatureC: Int,
    val condition: String
)

@Composable
internal fun rememberInfinityWeatherSnapshot(): InfinityWeatherSnapshot? {
    val context = LocalContext.current.applicationContext
    var snapshot by remember(context) { mutableStateOf<InfinityWeatherSnapshot?>(null) }
    LaunchedEffect(context) {
        while (true) {
            val fresh = withContext(Dispatchers.IO) { fetchInfinityWeather() }
            if (fresh != null) snapshot = fresh
            delay(30 * 60 * 1000L)
        }
    }
    return snapshot
}

private fun fetchInfinityWeather(): InfinityWeatherSnapshot? {
    val connection = (URL(
        "https://api.open-meteo.com/v1/forecast?latitude=18.4861&longitude=-69.9312&current=temperature_2m,weather_code&timezone=America%2FSanto_Domingo"
    ).openConnection() as? HttpURLConnection) ?: return null
    return try {
        connection.connectTimeout = 7000
        connection.readTimeout = 7000
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "application/json")
        if (connection.responseCode !in 200..299) return null
        val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        val current = json.optJSONObject("current") ?: return null
        val temperature = current.optDouble("temperature_2m", Double.NaN)
        if (!temperature.isFinite()) return null
        InfinityWeatherSnapshot(
            temperatureC = temperature.toInt(),
            condition = weatherCondition(current.optInt("weather_code", -1))
        )
    } catch (_: Exception) {
        null
    } finally {
        connection.disconnect()
    }
}

private fun weatherCondition(code: Int): String = when (code) {
    0 -> "Despejado"
    1, 2 -> "Poco nuboso"
    3 -> "Nublado"
    45, 48 -> "Neblina"
    51, 53, 55, 56, 57 -> "Llovizna"
    61, 63, 65, 66, 67 -> "Lluvia"
    71, 73, 75, 77 -> "Nieve"
    80, 81, 82 -> "Chubascos"
    85, 86 -> "Nieve"
    95, 96, 99 -> "Tormenta"
    else -> "Sin descripción"
}

internal data class InfinityNetworkSnapshot(
    val validated: Boolean,
    val wifiConnected: Boolean,
    val vpnActive: Boolean
) {
    val internetLabel: String get() = if (validated) "CONECTADO" else "SIN VALIDAR"
    val wifiLabel: String get() = if (wifiConnected) "CONECTADO" else "NO ACTIVO"
    val vpnLabel: String get() = if (vpnActive) "ACTIVA" else "NO ACTIVA"
    val summary: String get() = if (validated) "Red con acceso a Internet verificado." else "Sin acceso a Internet verificado."
}

@Composable
internal fun rememberInfinityNetworkSnapshot(): InfinityNetworkSnapshot {
    val context = LocalContext.current.applicationContext
    var snapshot by remember(context) { mutableStateOf(InfinityNetworkSnapshot(false, false, false)) }
    LaunchedEffect(context) {
        while (true) {
            snapshot = readInfinityNetworkSnapshot(context)
            delay(3000)
        }
    }
    return snapshot
}

@Suppress("DEPRECATION")
private fun readInfinityNetworkSnapshot(context: Context): InfinityNetworkSnapshot {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return InfinityNetworkSnapshot(false, false, false)
    val network = manager.activeNetwork
        ?: return InfinityNetworkSnapshot(false, false, false)
    val capabilities = manager.getNetworkCapabilities(network)
        ?: return InfinityNetworkSnapshot(false, false, false)
    return InfinityNetworkSnapshot(
        validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        wifiConnected = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        vpnActive = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    )
}
