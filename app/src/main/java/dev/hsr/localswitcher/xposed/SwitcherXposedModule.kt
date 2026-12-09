package dev.hsr.localswitcher.xposed

import android.app.Application
import android.content.Context
import android.database.Cursor
import android.os.Bundle
import android.os.Process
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Xposed / LSPatch entry point injected into the hooked game process.
 * Reads configuration via [SwitcherConfigProvider], applies redirection/SSL/native hooks in Local mode,
 * and reports runtime hook telemetry back to the Switcher UI via [SwitcherConfigProvider.call].
 */
class SwitcherXposedModule : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[HsrSwitcher]"

        @Volatile
        private var appContext: Context? = null

        @Volatile
        private var hookedPackageName: String = ""

        @Volatile
        private var activeState = SwitcherState(mode = ServerMode.OFFICIAL)

        @Volatile
        private var hooksInstalled = false

        @Volatile
        private var nativePatchesApplied = false

        @Volatile
        private var lastRedirectUrl: String = ""

        private val redirectCount = AtomicInteger(0)
        private val sslBypassCount = AtomicInteger(0)
        private val nativeAppliedCount = AtomicInteger(0)
        private val nativeFailedCount = AtomicInteger(0)
        private val nativeModulesLoaded = CopyOnWriteArraySet<String>()
        private val telemetryExecutor = Executors.newSingleThreadExecutor()
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == "dev.hsr.localswitcher" ||
            lpparam.packageName == "android"
        ) {
            return
        }

        XposedHelpers.findAndHookMethod(
            Application::class.java,
            "onCreate",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Context ?: return
                    appContext = app.applicationContext ?: app
                    hookedPackageName = lpparam.packageName

                    val state = fetchConfigFromProvider(appContext!!)
                    activeState = state
                    val initMsg = "Loaded in ${lpparam.packageName} mode=${state.mode.wireValue} url=${state.targetBaseUrl}"
                    XposedBridge.log("$TAG $initMsg")

                    if (state.mode == ServerMode.LOCAL) {
                        installHooksIfNeeded(lpparam.classLoader, state)
                    } else {
                        reportTelemetry(initMsg)
                    }
                }
            }
        )
    }

    private fun fetchConfigFromProvider(context: Context): SwitcherState {
        // Try ContentProvider.call() first, then fall back to query().
        val bundle = runCatching {
            context.contentResolver.call(
                SwitcherConfigProvider.CONFIG_URI,
                SwitcherConfigProvider.METHOD_GET_CONFIG,
                null,
                null
            )
        }.getOrNull()

        if (bundle != null && bundle.containsKey(SwitcherConfigProvider.COL_MODE)) {
            return SwitcherState(
                mode = ServerMode.fromWire(bundle.getString(SwitcherConfigProvider.COL_MODE)),
                targetBaseUrl = SwitcherConfigStore.normalizeBaseUrl(
                    bundle.getString(SwitcherConfigProvider.COL_TARGET_URL)
                ),
                probePath = SwitcherConfigStore.normalizeProbePath(
                    bundle.getString(SwitcherConfigProvider.COL_PROBE_PATH)
                ),
                targetPackagesCsv = bundle.getString(SwitcherConfigProvider.COL_PACKAGES_CSV)
                    ?: SwitcherState.DEFAULT_PACKAGES_CSV,
                targetDomainsCsv = bundle.getString(SwitcherConfigProvider.COL_DOMAINS_CSV)
                    ?: SwitcherState.DEFAULT_DOMAINS_CSV,
                sslUnpinning = bundle.getBoolean(SwitcherConfigProvider.COL_SSL_UNPINNING, true),
                hookJavaNetwork = bundle.getBoolean(SwitcherConfigProvider.COL_HOOK_JAVA, true),
                hookWebView = bundle.getBoolean(SwitcherConfigProvider.COL_HOOK_WEBVIEW, true),
                nativePatchesJson = bundle.getString(SwitcherConfigProvider.COL_NATIVE_PATCHES_JSON)
                    ?: SwitcherState.DEFAULT_PATCHES_JSON,
                updatedAtEpochMs = bundle.getLong(SwitcherConfigProvider.COL_UPDATED_AT, 0L)
            )
        }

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
                fun str(col: String, def: String = ""): String {
                    val idx = c.getColumnIndex(col)
                    return if (idx >= 0) c.getString(idx) ?: def else def
                }
                fun boolInt(col: String, def: Boolean): Boolean {
                    val idx = c.getColumnIndex(col)
                    return if (idx >= 0) c.getInt(idx) == 1 else def
                }
                SwitcherState(
                    mode = ServerMode.fromWire(str(SwitcherConfigProvider.COL_MODE)),
                    targetBaseUrl = SwitcherConfigStore.normalizeBaseUrl(str(SwitcherConfigProvider.COL_TARGET_URL)),
                    probePath = SwitcherConfigStore.normalizeProbePath(str(SwitcherConfigProvider.COL_PROBE_PATH)),
                    targetPackagesCsv = str(SwitcherConfigProvider.COL_PACKAGES_CSV, SwitcherState.DEFAULT_PACKAGES_CSV),
                    targetDomainsCsv = str(SwitcherConfigProvider.COL_DOMAINS_CSV, SwitcherState.DEFAULT_DOMAINS_CSV),
                    sslUnpinning = boolInt(SwitcherConfigProvider.COL_SSL_UNPINNING, true),
                    hookJavaNetwork = boolInt(SwitcherConfigProvider.COL_HOOK_JAVA, true),
                    hookWebView = boolInt(SwitcherConfigProvider.COL_HOOK_WEBVIEW, true),
                    nativePatchesJson = str(SwitcherConfigProvider.COL_NATIVE_PATCHES_JSON, "[]"),
                    updatedAtEpochMs = c.getColumnIndex(SwitcherConfigProvider.COL_UPDATED_AT)
                        .let { idx -> if (idx >= 0) c.getLong(idx) else 0L }
                )
            } ?: SwitcherState(mode = ServerMode.OFFICIAL)
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to read SwitcherConfigProvider, defaulting to Official: ${t.message}")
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

        reportTelemetry("Hooks armed for ${hookedPackageName} -> ${state.targetBaseUrl} (domains=${state.targetDomains.size})")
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
                        val rewritten = UrlRedirector.rewriteIfMatched(
                            raw,
                            current.targetBaseUrl,
                            current.targetDomains
                        ) ?: return
                        param.args[0] = rewritten
                        recordRedirect("URL", raw, rewritten)
                    }
                }
            )
        }.onFailure { XposedBridge.log("$TAG URL(String) hook error: ${it.message}") }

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
                            val rewritten = UrlRedirector.rewriteIfMatched(
                                raw,
                                current.targetBaseUrl,
                                current.targetDomains
                            ) ?: return
                            param.args[0] = rewritten
                            recordRedirect("OkHttp", raw, rewritten)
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
                        val rewritten = UrlRedirector.rewriteIfMatched(
                            raw,
                            current.targetBaseUrl,
                            current.targetDomains
                        ) ?: return
                        param.args[0] = rewritten
                        recordRedirect("WebView", raw, rewritten)
                    }
                }
            )
        }
    }

    private fun installSslUnpinningHooks(classLoader: ClassLoader) {
        val permissiveTrustManager = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val count = sslBypassCount.incrementAndGet()
                    if (count <= 3 || count % 10 == 0) {
                        reportTelemetry("Bypassed TrustManager check (#$count)")
                    }
                }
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
                                val count = sslBypassCount.incrementAndGet()
                                if (count <= 3 || count % 10 == 0) {
                                    reportTelemetry("Bypassed OkHttp CertificatePinner (#$count)")
                                }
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
                            val soName = "lib$libName.so"
                            nativeModulesLoaded.add(soName)
                            reportTelemetry("Native module loaded: $soName")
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
            reportTelemetry("libhsrswitcher.so unavailable; skipped native patches")
            return
        }

        var applied = 0
        var failed = 0
        for (entry in patches) {
            val base = NativePatchBridge.nativeFindModuleBase(entry.moduleName)
            if (base == 0L) {
                failed++
                continue
            }
            nativeModulesLoaded.add("${entry.moduleName}@0x${base.toString(16)}")
            val ok = NativePatchBridge.nativeApplyHexPatch(entry.moduleName, entry.rvaAddress, entry.patchBytesHex)
            if (ok) applied++ else failed++
            reportTelemetry("Native '${entry.name}' (${entry.moduleName}+0x${entry.rvaAddress.toString(16)}): ok=$ok")
        }
        nativeAppliedCount.set(applied)
        nativeFailedCount.set(failed)
        if (failed == 0 && applied > 0) {
            nativePatchesApplied = true
        }
    }

    private fun recordRedirect(kind: String, raw: String, rewritten: String) {
        val total = redirectCount.incrementAndGet()
        lastRedirectUrl = rewritten
        val logText = "[$kind #$total] $raw -> $rewritten"
        XposedBridge.log("$TAG $logText")
        reportTelemetry(logText)
    }

    private fun reportTelemetry(message: String) {
        val ctx = appContext ?: return
        val pkg = hookedPackageName
        val mode = activeState.mode.wireValue
        val baseUrl = activeState.targetBaseUrl
        val redirects = redirectCount.get()
        val ssl = sslBypassCount.get()
        val applied = nativeAppliedCount.get()
        val failed = nativeFailedCount.get()
        val lastUrl = lastRedirectUrl
        val modules = nativeModulesLoaded.joinToString(", ")
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$stamp] $message"

        telemetryExecutor.execute {
            runCatching {
                val extras = Bundle().apply {
                    putString(SwitcherConfigProvider.EXTRA_PACKAGE_NAME, pkg)
                    putInt(SwitcherConfigProvider.EXTRA_PID, Process.myPid())
                    putString(SwitcherConfigProvider.EXTRA_APPLIED_MODE, mode)
                    putString(SwitcherConfigProvider.EXTRA_TARGET_URL, baseUrl)
                    putInt(SwitcherConfigProvider.EXTRA_REDIRECT_COUNT, redirects)
                    putInt(SwitcherConfigProvider.EXTRA_SSL_BYPASS_COUNT, ssl)
                    putString(SwitcherConfigProvider.EXTRA_NATIVE_MODULES, modules)
                    putInt(SwitcherConfigProvider.EXTRA_NATIVE_APPLIED, applied)
                    putInt(SwitcherConfigProvider.EXTRA_NATIVE_FAILED, failed)
                    putString(SwitcherConfigProvider.EXTRA_LAST_REDIRECT_URL, lastUrl)
                    putString(SwitcherConfigProvider.EXTRA_LOG_LINE, line)
                }
                ctx.contentResolver.call(
                    SwitcherConfigProvider.CONFIG_URI,
                    SwitcherConfigProvider.METHOD_REPORT_STATUS,
                    null,
                    extras
                )
            }
        }
    }
}
