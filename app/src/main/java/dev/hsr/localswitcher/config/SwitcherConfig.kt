package dev.hsr.localswitcher.config

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Target server mode selected in the Switcher UI and queried by the hooked client process.
 */
enum class ServerMode(val wireValue: String) {
    OFFICIAL("official"),
    LOCAL("local");

    companion object {
        fun fromWire(value: String?): ServerMode =
            if (value.equals(LOCAL.wireValue, ignoreCase = true)) LOCAL else OFFICIAL
    }
}

/**
 * Validated RVA hex patch entry targeting a native library such as libil2cpp.so.
 */
data class NativePatchEntry(
    val name: String,
    val moduleName: String,
    val rvaAddress: Long,
    val patchBytesHex: String
)

/**
 * Persisted configuration for switching HSR Android between Official servers and a Local dispatch URL.
 */
data class SwitcherState(
    val mode: ServerMode = ServerMode.LOCAL,
    val targetBaseUrl: String = DEFAULT_LOCAL_URL,
    val probePath: String = DEFAULT_PROBE_PATH,
    val targetPackagesCsv: String = DEFAULT_PACKAGES_CSV,
    val targetDomainsCsv: String = DEFAULT_DOMAINS_CSV,
    val sslUnpinning: Boolean = true,
    val hookJavaNetwork: Boolean = true,
    val hookWebView: Boolean = true,
    val nativePatchesJson: String = DEFAULT_PATCHES_JSON,
    val updatedAtEpochMs: Long = 0L
) {
    val targetPackages: List<String>
        get() = SwitcherConfigStore.parseCsvTokens(targetPackagesCsv, DEFAULT_PACKAGES_CSV)

    val targetDomains: List<String>
        get() = SwitcherConfigStore.parseCsvTokens(targetDomainsCsv, DEFAULT_DOMAINS_CSV)

    companion object {
        const val DEFAULT_LOCAL_URL = "http://127.0.0.1:21000"
        const val DEFAULT_PROBE_PATH = "/query_dispatch"
        const val DEFAULT_PACKAGES_CSV =
            "com.HoYoverse.hkrpgoversea, com.miHoYo.hkrpg, com.HoYoverse.hkrpgoversea.beta, com.miHoYo.hkrpg.beta"
        const val DEFAULT_DOMAINS_CSV =
            "hoyoverse.com, starrails.com, mihoyo.com, bhsr.com, hoyolab.com"
        const val DEFAULT_PATCHES_JSON = "[]"
    }
}

/**
 * Runtime hook telemetry reported back from a hooked client process via [SwitcherConfigProvider.call].
 */
data class HookTelemetryState(
    val packageName: String = "",
    val pid: Int = 0,
    val appliedMode: String = "",
    val targetBaseUrl: String = "",
    val redirectCount: Int = 0,
    val sslBypassCount: Int = 0,
    val nativeLoadedModules: String = "",
    val nativePatchesApplied: Int = 0,
    val nativePatchesFailed: Int = 0,
    val lastRedirectUrl: String = "",
    val lastEventTimeMs: Long = 0L,
    val recentLogs: List<String> = emptyList()
)

/**
 * Reads and persists [SwitcherState] in private SharedPreferences for UI and ContentProvider access.
 */
object SwitcherConfigStore {
    private const val PREFS_NAME = "hsr_switcher_config"
    private const val KEY_MODE = "mode"
    private const val KEY_TARGET_URL = "target_base_url"
    private const val KEY_PROBE_PATH = "probe_path"
    private const val KEY_PACKAGES_CSV = "target_packages_csv"
    private const val KEY_DOMAINS_CSV = "target_domains_csv"
    private const val KEY_SSL_UNPINNING = "ssl_unpinning"
    private const val KEY_HOOK_JAVA = "hook_java_network"
    private const val KEY_HOOK_WEBVIEW = "hook_webview"
    private const val KEY_NATIVE_PATCHES_JSON = "native_patches_json"
    private const val KEY_UPDATED_AT = "updated_at_ms"

    fun load(context: Context): SwitcherState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SwitcherState(
            mode = ServerMode.fromWire(prefs.getString(KEY_MODE, ServerMode.LOCAL.wireValue)),
            targetBaseUrl = normalizeBaseUrl(prefs.getString(KEY_TARGET_URL, SwitcherState.DEFAULT_LOCAL_URL)),
            probePath = normalizeProbePath(prefs.getString(KEY_PROBE_PATH, SwitcherState.DEFAULT_PROBE_PATH)),
            targetPackagesCsv = prefs.getString(KEY_PACKAGES_CSV, SwitcherState.DEFAULT_PACKAGES_CSV)
                ?.trim()?.ifEmpty { SwitcherState.DEFAULT_PACKAGES_CSV }
                ?: SwitcherState.DEFAULT_PACKAGES_CSV,
            targetDomainsCsv = prefs.getString(KEY_DOMAINS_CSV, SwitcherState.DEFAULT_DOMAINS_CSV)
                ?.trim()?.ifEmpty { SwitcherState.DEFAULT_DOMAINS_CSV }
                ?: SwitcherState.DEFAULT_DOMAINS_CSV,
            sslUnpinning = prefs.getBoolean(KEY_SSL_UNPINNING, true),
            hookJavaNetwork = prefs.getBoolean(KEY_HOOK_JAVA, true),
            hookWebView = prefs.getBoolean(KEY_HOOK_WEBVIEW, true),
            nativePatchesJson = prefs.getString(KEY_NATIVE_PATCHES_JSON, SwitcherState.DEFAULT_PATCHES_JSON)
                ?: SwitcherState.DEFAULT_PATCHES_JSON,
            updatedAtEpochMs = prefs.getLong(KEY_UPDATED_AT, 0L)
        )
    }

    fun save(context: Context, state: SwitcherState): SwitcherState {
        val normalized = state.copy(
            targetBaseUrl = normalizeBaseUrl(state.targetBaseUrl),
            probePath = normalizeProbePath(state.probePath),
            targetPackagesCsv = parseCsvTokens(state.targetPackagesCsv, SwitcherState.DEFAULT_PACKAGES_CSV)
                .joinToString(", "),
            targetDomainsCsv = parseCsvTokens(state.targetDomainsCsv, SwitcherState.DEFAULT_DOMAINS_CSV)
                .joinToString(", "),
            nativePatchesJson = state.nativePatchesJson.trim().ifEmpty { SwitcherState.DEFAULT_PATCHES_JSON },
            updatedAtEpochMs = System.currentTimeMillis()
        )
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, normalized.mode.wireValue)
            .putString(KEY_TARGET_URL, normalized.targetBaseUrl)
            .putString(KEY_PROBE_PATH, normalized.probePath)
            .putString(KEY_PACKAGES_CSV, normalized.targetPackagesCsv)
            .putString(KEY_DOMAINS_CSV, normalized.targetDomainsCsv)
            .putBoolean(KEY_SSL_UNPINNING, normalized.sslUnpinning)
            .putBoolean(KEY_HOOK_JAVA, normalized.hookJavaNetwork)
            .putBoolean(KEY_HOOK_WEBVIEW, normalized.hookWebView)
            .putString(KEY_NATIVE_PATCHES_JSON, normalized.nativePatchesJson)
            .putLong(KEY_UPDATED_AT, normalized.updatedAtEpochMs)
            .apply()
        return normalized
    }

    fun normalizeBaseUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty().trimEnd('/')
        if (trimmed.isEmpty()) return SwitcherState.DEFAULT_LOCAL_URL
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    fun normalizeProbePath(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return SwitcherState.DEFAULT_PROBE_PATH
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    fun parseCsvTokens(raw: String?, fallbackCsv: String): List<String> {
        val tokens = raw.orEmpty()
            .split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return if (tokens.isNotEmpty()) {
            tokens
        } else {
            fallbackCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    /**
     * Parses and validates a JSON array of native patch descriptors:
     * [{"name": "example", "module": "libil2cpp.so", "rvaHex": "0x123456", "patchHex": "000080D2C0035FD6"}]
     */
    fun parseAndValidateNativePatches(jsonText: String): Result<List<NativePatchEntry>> {
        return runCatching {
            val trimmed = jsonText.trim().ifEmpty { "[]" }
            val array = JSONArray(trimmed)
            val entries = ArrayList<NativePatchEntry>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val name = obj.optString("name", "patch_$i").trim().ifEmpty { "patch_$i" }
                val moduleName = obj.optString("module", "libil2cpp.so").trim()
                require(moduleName.isNotEmpty() && moduleName.endsWith(".so")) {
                    "Entry '$name': module must be a .so filename (e.g. libil2cpp.so)"
                }

                val rvaText = obj.getString("rvaHex").trim().removePrefix("0x").removePrefix("0X")
                val rva = rvaText.toLongOrNull(16)
                    ?: throw IllegalArgumentException("Entry '$name': invalid hex RVA '${obj.optString("rvaHex")}'")
                require(rva > 0L) { "Entry '$name': rvaHex must be > 0" }

                val hexClean = obj.getString("patchHex").replace("\\s+".toRegex(), "")
                require(hexClean.isNotEmpty() && hexClean.length % 2 == 0) {
                    "Entry '$name': patchHex must contain an even number of hex digits"
                }
                require(hexClean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                    "Entry '$name': patchHex contains non-hex characters"
                }

                entries += NativePatchEntry(
                    name = name,
                    moduleName = moduleName,
                    rvaAddress = rva,
                    patchBytesHex = hexClean.uppercase()
                )
            }
            entries
        }
    }
}

/**
 * Thread-safe persistence for hook telemetry events written via [SwitcherConfigProvider.call].
 */
object HookTelemetryStore {
    private const val PREFS_NAME = "hsr_switcher_telemetry"
    private const val KEY_PACKAGE = "package_name"
    private const val KEY_PID = "pid"
    private const val KEY_APPLIED_MODE = "applied_mode"
    private const val KEY_TARGET_URL = "target_base_url"
    private const val KEY_REDIRECT_COUNT = "redirect_count"
    private const val KEY_SSL_BYPASS_COUNT = "ssl_bypass_count"
    private const val KEY_NATIVE_MODULES = "native_loaded_modules"
    private const val KEY_NATIVE_APPLIED = "native_patches_applied"
    private const val KEY_NATIVE_FAILED = "native_patches_failed"
    private const val KEY_LAST_REDIRECT_URL = "last_redirect_url"
    private const val KEY_LAST_EVENT_MS = "last_event_ms"
    private const val KEY_LOGS_JSON = "recent_logs_json"
    private const val MAX_LOG_LINES = 80

    private val lock = Any()

    fun load(context: Context): HookTelemetryState {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val logs = parseLogs(prefs.getString(KEY_LOGS_JSON, "[]"))
            return HookTelemetryState(
                packageName = prefs.getString(KEY_PACKAGE, "") ?: "",
                pid = prefs.getInt(KEY_PID, 0),
                appliedMode = prefs.getString(KEY_APPLIED_MODE, "") ?: "",
                targetBaseUrl = prefs.getString(KEY_TARGET_URL, "") ?: "",
                redirectCount = prefs.getInt(KEY_REDIRECT_COUNT, 0),
                sslBypassCount = prefs.getInt(KEY_SSL_BYPASS_COUNT, 0),
                nativeLoadedModules = prefs.getString(KEY_NATIVE_MODULES, "") ?: "",
                nativePatchesApplied = prefs.getInt(KEY_NATIVE_APPLIED, 0),
                nativePatchesFailed = prefs.getInt(KEY_NATIVE_FAILED, 0),
                lastRedirectUrl = prefs.getString(KEY_LAST_REDIRECT_URL, "") ?: "",
                lastEventTimeMs = prefs.getLong(KEY_LAST_EVENT_MS, 0L),
                recentLogs = logs
            )
        }
    }

    fun recordUpdate(
        context: Context,
        packageName: String,
        pid: Int,
        appliedMode: String,
        targetBaseUrl: String,
        redirectCount: Int,
        sslBypassCount: Int,
        nativeLoadedModules: String,
        nativePatchesApplied: Int,
        nativePatchesFailed: Int,
        lastRedirectUrl: String,
        logLine: String?
    ): HookTelemetryState {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existingLogs = parseLogs(prefs.getString(KEY_LOGS_JSON, "[]")).toMutableList()
            if (!logLine.isNullOrBlank()) {
                existingLogs.add(logLine.trim())
                while (existingLogs.size > MAX_LOG_LINES) {
                    existingLogs.removeAt(0)
                }
            }
            val now = System.currentTimeMillis()
            val arr = JSONArray()
            existingLogs.forEach { arr.put(it) }

            prefs.edit()
                .putString(KEY_PACKAGE, packageName)
                .putInt(KEY_PID, pid)
                .putString(KEY_APPLIED_MODE, appliedMode)
                .putString(KEY_TARGET_URL, targetBaseUrl)
                .putInt(KEY_REDIRECT_COUNT, redirectCount)
                .putInt(KEY_SSL_BYPASS_COUNT, sslBypassCount)
                .putString(KEY_NATIVE_MODULES, nativeLoadedModules)
                .putInt(KEY_NATIVE_APPLIED, nativePatchesApplied)
                .putInt(KEY_NATIVE_FAILED, nativePatchesFailed)
                .putString(KEY_LAST_REDIRECT_URL, lastRedirectUrl)
                .putLong(KEY_LAST_EVENT_MS, now)
                .putString(KEY_LOGS_JSON, arr.toString())
                .commit()

            return HookTelemetryState(
                packageName = packageName,
                pid = pid,
                appliedMode = appliedMode,
                targetBaseUrl = targetBaseUrl,
                redirectCount = redirectCount,
                sslBypassCount = sslBypassCount,
                nativeLoadedModules = nativeLoadedModules,
                nativePatchesApplied = nativePatchesApplied,
                nativePatchesFailed = nativePatchesFailed,
                lastRedirectUrl = lastRedirectUrl,
                lastEventTimeMs = now,
                recentLogs = existingLogs
            )
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        }
    }

    private fun parseLogs(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            List(arr.length()) { idx -> arr.optString(idx, "") }.filter { it.isNotEmpty() }
        }.getOrDefault(emptyList())
    }
}
