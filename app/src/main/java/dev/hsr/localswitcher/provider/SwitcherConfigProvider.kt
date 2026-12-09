package dev.hsr.localswitcher.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import dev.hsr.localswitcher.config.HookTelemetryStore
import dev.hsr.localswitcher.config.SwitcherConfigStore

/**
 * Exported ContentProvider exposing active Switcher settings and accepting runtime hook telemetry
 * via [call] (`report_status`, `get_config`, `clear_telemetry`) without root.
 */
class SwitcherConfigProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "dev.hsr.localswitcher.provider"
        val CONFIG_URI: Uri = Uri.parse("content://$AUTHORITY/config")

        const val METHOD_GET_CONFIG = "get_config"
        const val METHOD_REPORT_STATUS = "report_status"
        const val METHOD_CLEAR_TELEMETRY = "clear_telemetry"

        const val COL_MODE = "mode"
        const val COL_TARGET_URL = "target_base_url"
        const val COL_PROBE_PATH = "probe_path"
        const val COL_PACKAGES_CSV = "target_packages_csv"
        const val COL_DOMAINS_CSV = "target_domains_csv"
        const val COL_SSL_UNPINNING = "ssl_unpinning"
        const val COL_HOOK_JAVA = "hook_java_network"
        const val COL_HOOK_WEBVIEW = "hook_webview"
        const val COL_NATIVE_PATCHES_JSON = "native_patches_json"
        const val COL_UPDATED_AT = "updated_at_ms"

        const val EXTRA_PACKAGE_NAME = "package_name"
        const val EXTRA_PID = "pid"
        const val EXTRA_APPLIED_MODE = "applied_mode"
        const val EXTRA_TARGET_URL = "target_base_url"
        const val EXTRA_REDIRECT_COUNT = "redirect_count"
        const val EXTRA_SSL_BYPASS_COUNT = "ssl_bypass_count"
        const val EXTRA_NATIVE_MODULES = "native_loaded_modules"
        const val EXTRA_NATIVE_APPLIED = "native_patches_applied"
        const val EXTRA_NATIVE_FAILED = "native_patches_failed"
        const val EXTRA_LAST_REDIRECT_URL = "last_redirect_url"
        const val EXTRA_LOG_LINE = "log_line"

        private val COLUMNS = arrayOf(
            COL_MODE,
            COL_TARGET_URL,
            COL_PROBE_PATH,
            COL_PACKAGES_CSV,
            COL_DOMAINS_CSV,
            COL_SSL_UNPINNING,
            COL_HOOK_JAVA,
            COL_HOOK_WEBVIEW,
            COL_NATIVE_PATCHES_JSON,
            COL_UPDATED_AT
        )
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        val state = SwitcherConfigStore.load(ctx)
        val cursor = MatrixCursor(COLUMNS, 1)
        cursor.addRow(
            arrayOf<Any>(
                state.mode.wireValue,
                state.targetBaseUrl,
                state.probePath,
                state.targetPackagesCsv,
                state.targetDomainsCsv,
                if (state.sslUnpinning) 1 else 0,
                if (state.hookJavaNetwork) 1 else 0,
                if (state.hookWebView) 1 else 0,
                state.nativePatchesJson,
                state.updatedAtEpochMs
            )
        )
        return cursor
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        return when (method) {
            METHOD_GET_CONFIG -> {
                val state = SwitcherConfigStore.load(ctx)
                Bundle().apply {
                    putString(COL_MODE, state.mode.wireValue)
                    putString(COL_TARGET_URL, state.targetBaseUrl)
                    putString(COL_PROBE_PATH, state.probePath)
                    putString(COL_PACKAGES_CSV, state.targetPackagesCsv)
                    putString(COL_DOMAINS_CSV, state.targetDomainsCsv)
                    putBoolean(COL_SSL_UNPINNING, state.sslUnpinning)
                    putBoolean(COL_HOOK_JAVA, state.hookJavaNetwork)
                    putBoolean(COL_HOOK_WEBVIEW, state.hookWebView)
                    putString(COL_NATIVE_PATCHES_JSON, state.nativePatchesJson)
                    putLong(COL_UPDATED_AT, state.updatedAtEpochMs)
                }
            }

            METHOD_REPORT_STATUS -> {
                val data = extras ?: return Bundle().apply { putBoolean("ok", false) }
                val updated = HookTelemetryStore.recordUpdate(
                    context = ctx,
                    packageName = data.getString(EXTRA_PACKAGE_NAME, "") ?: "",
                    pid = data.getInt(EXTRA_PID, 0),
                    appliedMode = data.getString(EXTRA_APPLIED_MODE, "") ?: "",
                    targetBaseUrl = data.getString(EXTRA_TARGET_URL, "") ?: "",
                    redirectCount = data.getInt(EXTRA_REDIRECT_COUNT, 0),
                    sslBypassCount = data.getInt(EXTRA_SSL_BYPASS_COUNT, 0),
                    nativeLoadedModules = data.getString(EXTRA_NATIVE_MODULES, "") ?: "",
                    nativePatchesApplied = data.getInt(EXTRA_NATIVE_APPLIED, 0),
                    nativePatchesFailed = data.getInt(EXTRA_NATIVE_FAILED, 0),
                    lastRedirectUrl = data.getString(EXTRA_LAST_REDIRECT_URL, "") ?: "",
                    logLine = data.getString(EXTRA_LOG_LINE)
                )
                Bundle().apply {
                    putBoolean("ok", true)
                    putLong("last_event_ms", updated.lastEventTimeMs)
                }
            }

            METHOD_CLEAR_TELEMETRY -> {
                HookTelemetryStore.clear(ctx)
                Bundle().apply { putBoolean("ok", true) }
            }

            else -> super.call(method, arg, extras)
        }
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.$AUTHORITY.config"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
