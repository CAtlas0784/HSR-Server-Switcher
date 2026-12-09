package dev.hsr.localswitcher.xposed

import android.app.Application
import android.content.Context
import android.database.Cursor
import android.webkit.WebView
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.hsr.localswitcher.config.ServerMode
import dev.hsr.localswitcher.config.SwitcherConfigStore
import dev.hsr.localswitcher.config.SwitcherState
import dev.hsr.localswitcher.nativebridge.NativePatchBridge
import dev.hsr.localswitcher.provider.SwitcherConfigProvider
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Xposed / LSPatch entry point injected into the target HSR process.
 * Reads the current Official vs Local mode from [SwitcherConfigProvider] on Application startup
 * and applies Java HTTP/WebView/SSL/native hooks only when [ServerMode.LOCAL] is active.
 */
class SwitcherXposedModule : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[HsrSwitcher]"

        @Volatile
        private var activeState = SwitcherState(mode = ServerMode.OFFICIAL)

        @Volatile
        private var hooksInstalled = false

        @Volatile
        private var nativePatchesApplied = false
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == "dev.hsr.localswitcher" ||
            lpparam.packageName == "android"
        ) {
            return
        }

        // Wait until Application.onCreate so we have a valid Context to query ContentResolver.
        XposedHelpers.findAndHookMethod(
            Application::class.java,
            "onCreate",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Context ?: return
                    val state = queryConfigFromProvider(app)
                    activeState = state
                    XposedBridge.log("$TAG Loaded in ${lpparam.packageName} mode=${state.mode.wireValue} url=${state.targetBaseUrl}")

                    if (state.mode == ServerMode.LOCAL) {
                        installHooksIfNeeded(lpparam.classLoader, state)
                    } else {
                        XposedBridge.log("$TAG Official mode active -> passthrough")
                    }
                }
            }
        )
    }

    private fun queryConfigFromProvider(context: Context): SwitcherState {
        return try {
            val cursor: Cursor? = context.contentResolver.query(
                SwitcherConfigProvider.CONFIG_URI,
                null,
                null,
                null,
                null
            )
            cursor?.use { c ->
                if (!c.moveToFirst()) return SwitcherState(mode = ServerMode.OFFICIAL)
                SwitcherState(
                    mode = ServerMode.fromWire(c.getString(c.getColumnIndexOrThrow(SwitcherConfigProvider.COL_MODE))),
                    targetBaseUrl = SwitcherConfigStore.normalizeBaseUrl(
                        c.getString(c.getColumnIndexOrThrow(SwitcherConfigProvider.COL_TARGET_URL))
                    ),
                    sslUnpinning = c.getInt(c.getColumnIndexOrThrow(SwitcherConfigProvider.COL_SSL_UNPINNING)) == 1,
                    hookJavaNetwork = c.getInt(c.getColumnIndexOrThrow(SwitcherConfigProvider.COL_HOOK_JAVA)) == 1,
                    hookWebView = c.getInt(c.getColumnIndexOrThrow(SwitcherConfigProvider.COL_HOOK_WEBVIEW)) == 1,
                    nativePatchesJson = c.getString(c.getColumnIndexOrThrow(SwitcherConfigProvider.COL_NATIVE_PATCHES_JSON))
                        ?: "[]",
                    updatedAtEpochMs = c.getLong(c.getColumnIndexOrThrow(SwitcherConfigProvider.COL_UPDATED_AT))
                )
            } ?: SwitcherState(mode = ServerMode.OFFICIAL)
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to query SwitcherConfigProvider, defaulting to Official: ${t.message}")
            SwitcherState(mode = ServerMode.OFFICIAL)
        }
    }

    private fun installHooksIfNeeded(classLoader: ClassLoader, state: SwitcherState) {
        if (!hooksInstalled) {
            hooksInstalled = true
            if (state.hookJavaNetwork) {
                installJavaUrlHooks(classLoader)
            }
            if (state.sslUnpinning) {
                installSslUnpinningHooks(classLoader)
            }
            if (state.hookWebView) {
                installWebViewHooks()
            }
            installSystemLoadLibraryWatcher(classLoader)
        }

        if (!nativePatchesApplied) {
            tryApplyNativePatches(state)
        }
    }

    private fun installJavaUrlHooks(classLoader: ClassLoader) {
        runCatching {
            XposedHelpers.findAndHookConstructor(
                URL::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val current = activeState
                        if (current.mode != ServerMode.LOCAL) return
                        val raw = param.args[0] as? String ?: return
                        val rewritten = UrlRedirector.rewriteIfMatched(raw, current.targetBaseUrl)
                        if (rewritten != null) {
                            param.args[0] = rewritten
                            XposedBridge.log("$TAG URL redirect: $raw -> $rewritten")
                        }
                    }
                }
            )
        }.onFailure { XposedBridge.log("$TAG URL(String) hook error: ${it.message}") }

        // Hook OkHttp3 Request.Builder.url(String) when packaged inside the client SDK.
        runCatching {
            val reqBuilder = XposedHelpers.findClassIfExists("okhttp3.Request\$Builder", classLoader)
            if (reqBuilder != null) {
                XposedHelpers.findAndHookMethod(
                    reqBuilder,
                    "url",
                    String::class.java,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val current = activeState
                            if (current.mode != ServerMode.LOCAL) return
                            val raw = param.args[0] as? String ?: return
                            val rewritten = UrlRedirector.rewriteIfMatched(raw, current.targetBaseUrl)
                            if (rewritten != null) {
                                param.args[0] = rewritten
                                XposedBridge.log("$TAG OkHttp redirect: $raw -> $rewritten")
                            }
                        }
                    }
                )
            }
        }
    }

    private fun installWebViewHooks() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                WebView::class.java,
                "loadUrl",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val current = activeState
                        if (current.mode != ServerMode.LOCAL) return
                        val raw = param.args[0] as? String ?: return
                        val rewritten = UrlRedirector.rewriteIfMatched(raw, current.targetBaseUrl)
                        if (rewritten != null) {
                            param.args[0] = rewritten
                            XposedBridge.log("$TAG WebView redirect: $raw -> $rewritten")
                        }
                    }
                }
            )
        }
    }

    private fun installSslUnpinningHooks(classLoader: ClassLoader) {
        val permissiveTrustManager = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        val permissiveVerifier = HostnameVerifier { _, _ -> true }

        runCatching {
            XposedHelpers.findAndHookMethod(
                SSLContext::class.java,
                "init",
                Array<javax.net.ssl.KeyManager>::class.java,
                Array<TrustManager>::class.java,
                SecureRandom::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (activeState.mode != ServerMode.LOCAL) return
                        param.args[1] = permissiveTrustManager
                    }
                }
            )
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                HttpsURLConnection::class.java,
                "setDefaultHostnameVerifier",
                HostnameVerifier::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (activeState.mode != ServerMode.LOCAL) return
                        param.args[0] = permissiveVerifier
                    }
                }
            )
            XposedHelpers.findAndHookMethod(
                HttpURLConnection::class.java,
                "getResponseCode",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (activeState.mode != ServerMode.LOCAL) return
                        val conn = param.thisObject as? HttpsURLConnection ?: return
                        conn.hostnameVerifier = permissiveVerifier
                    }
                }
            )
        }

        runCatching {
            val pinnerClass = XposedHelpers.findClassIfExists("okhttp3.CertificatePinner", classLoader)
            if (pinnerClass != null) {
                XposedBridge.hookAllMethods(
                    pinnerClass,
                    "check",
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (activeState.mode == ServerMode.LOCAL) {
                                param.result = null
                            }
                        }
                    }
                )
            }
        }
    }

    private fun installSystemLoadLibraryWatcher(classLoader: ClassLoader) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                System::class.java,
                "loadLibrary",
                String::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val libName = param.args[0] as? String ?: return
                        if (activeState.mode == ServerMode.LOCAL &&
                            (libName.contains("il2cpp", ignoreCase = true) ||
                                libName.contains("unity", ignoreCase = true))
                        ) {
                            XposedBridge.log("$TAG Native library loaded: lib$libName.so")
                            tryApplyNativePatches(activeState)
                        }
                    }
                }
            )
        }
        @Suppress("UNUSED_EXPRESSION")
        classLoader
    }

    private fun tryApplyNativePatches(state: SwitcherState) {
        val patches = SwitcherConfigStore.parseAndValidateNativePatches(state.nativePatchesJson).getOrNull()
        if (patches.isNullOrEmpty()) return
        if (!NativePatchBridge.isLoaded) {
            XposedBridge.log("$TAG libhsrswitcher.so not loaded; skipping native patches")
            return
        }

        var allApplied = true
        for (entry in patches) {
            val base = NativePatchBridge.nativeFindModuleBase(entry.moduleName)
            if (base == 0L) {
                allApplied = false
                continue
            }
            val ok = NativePatchBridge.nativeApplyHexPatch(entry.moduleName, entry.rvaAddress, entry.patchBytesHex)
            XposedBridge.log(
                "$TAG Native patch '${entry.name}' (${entry.moduleName}+0x${entry.rvaAddress.toString(16)}): ok=$ok"
            )
            if (!ok) allApplied = false
        }
        if (allApplied) {
            nativePatchesApplied = true
        }
    }
}
