# HSR Server Switcher (Android)

Standalone non-root companion Xposed/LSPatch module (`dev.hsr.localswitcher`) for switching Honkai: Star Rail on Android between **Official Servers** and any **Local Dispatch Server** (default `http://127.0.0.1:21000`).

> Licensed under the [MIT License](LICENSE).

## Features

- **Mode Switch (`Official` ⇄ `Local :21000`)**:
  - In **Official** mode, hooks stay idle (passthrough) so the client connects directly to official servers.
  - In **Local** mode, redirects Java HTTP / `OkHttp` / `WebView` requests matching HoYoverse dispatch & SDK domains to the configured local URL and bypasses Java SSL pinning (`TrustManager` / `HostnameVerifier` / `OkHttp CertificatePinner`).
- **Non-Root `ContentProvider` Config & Telemetry Bridge**:
  - Exposes live settings via `content://dev.hsr.localswitcher.provider/config` (`get_config`) and receives hook telemetry via `call("report_status", ...)` so the **Hook Status** tab displays the hooked package, active mode, intercepted request count, SSL bypass count, loaded native modules, and live logs directly on the device.
- **Zero-Hardcode Rule Configuration**:
  - Local Dispatch URL, health probe path, target game packages, and redirect domain rules are all editable directly in the UI.
- **Configurable Native RVA Patch Profile (`libhsrswitcher.so`)**:
  - Built-in JSON editor and validator for supplying version-specific `libil2cpp.so` RVA hex patches (`arm64-v8a` / `x86_64`) without recompiling the APK.
- **Built-in No-PC Setup Guide**:
  - Step-by-step instructions directly inside the app for **AntiSplit M** + **Shizuku** (Wireless Debugging) + `Android/data` backup + **LSPatch**.

## Building Locally

Requires JDK 17+, Android SDK (`compileSdk 36`), NDK, and CMake `3.22.1`.

```bash
./gradlew testReleaseUnitTest assembleRelease --no-daemon
```

Output APK: `app/build/outputs/apk/release/app-release.apk`.
