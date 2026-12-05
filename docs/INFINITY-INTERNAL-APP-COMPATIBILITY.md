# INFINITY internal-app window compatibility

INFINITY can host an installed Android app inside an AURORA window only when that app explicitly exposes a web surface in its signed Android manifest. Arbitrary third-party native Android activities cannot be embedded in another ordinary Android app's window; Android's task/window security model does not provide that capability to unprivileged apps.

A compatible app declares an HTTPS entry point inside its `<application>` element:

```xml
<meta-data
    android:name="com.infinity.core.INTERNAL_WEB_URL"
    android:value="https://app.example.com/infinity/" />
```

INFINITY validates the URL and opens it in a separate AURORA window. Compatible apps default to internal mode. The user can select internal or external launch independently for each compatible package from the app's Options menu. Apps without this manifest contract always remain external.

The internal WebView:
- requires HTTPS and a DNS hostname;
- disables file and content access, mixed content, third-party cookies and multiple windows;
- does not expose a JavaScript bridge;
- keeps same-origin HTTPS navigation inside the AURORA window;
- opens other HTTPS origins externally and blocks non-HTTPS navigation.

This is a web-surface compatibility contract, not a mechanism for embedding arbitrary native app screens. The original app remains installed and is launched normally whenever external mode is selected.
