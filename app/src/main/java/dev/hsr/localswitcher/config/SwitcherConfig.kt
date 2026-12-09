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
 * Persisted configuration for switching HSR Android between Official servers and a Local dispatch URL (:21000).
 */
data class SwitcherState(
    val mode: ServerMode = ServerMode.LOCAL,
    val targetBaseUrl: String = DEFAULT_LOCAL_URL,
    val sslUnpinning: Boolean = true,
    val hookJavaNetwork: Boolean = true,
    val hookWebView: Boolean = true,
    val nativePatchesJson: String = DEFAULT_PATCHES_JSON,
    val updatedAtEpochMs: Long = 0L
) {
    companion object {
        const val DEFAULT_LOCAL_URL = "http://127.0.0.1:21000"
        const val DEFAULT_PATCHES_JSON = "[]"
    }
}

/**
 * Reads and persists [SwitcherState] in private SharedPreferences for UI and ContentProvider access.
 */
object SwitcherConfigStore {
    private const val PREFS_NAME = "hsr_switcher_config"
    private const val KEY_MODE = "mode"
    private const val KEY_TARGET_URL = "target_base_url"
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
            nativePatchesJson = state.nativePatchesJson.trim().ifEmpty { SwitcherState.DEFAULT_PATCHES_JSON },
            updatedAtEpochMs = System.currentTimeMillis()
        )
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, normalized.mode.wireValue)
            .putString(KEY_TARGET_URL, normalized.targetBaseUrl)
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

    fun formatSampleProfile(): String {
        val sample = JSONArray().put(
            JSONObject()
                .put("name", "example_nop_stub_do_not_use_blindly")
                .put("module", "libil2cpp.so")
                .put("rvaHex", "0x0")
                .put("patchHex", "")
        )
        return sample.toString(2)
    }
}
