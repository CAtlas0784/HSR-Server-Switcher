package dev.hsr.localswitcher.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import dev.hsr.localswitcher.config.SwitcherConfigStore

/**
 * Read-only ContentProvider exposing active Switcher settings to hooked game processes
 * without relying on world-readable files blocked on non-root Android 11+ devices.
 */
class SwitcherConfigProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "dev.hsr.localswitcher.provider"
        val CONFIG_URI: Uri = Uri.parse("content://$AUTHORITY/config")

        const val COL_MODE = "mode"
        const val COL_TARGET_URL = "target_base_url"
        const val COL_SSL_UNPINNING = "ssl_unpinning"
        const val COL_HOOK_JAVA = "hook_java_network"
        const val COL_HOOK_WEBVIEW = "hook_webview"
        const val COL_NATIVE_PATCHES_JSON = "native_patches_json"
        const val COL_UPDATED_AT = "updated_at_ms"

        private val COLUMNS = arrayOf(
            COL_MODE,
            COL_TARGET_URL,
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
                if (state.sslUnpinning) 1 else 0,
                if (state.hookJavaNetwork) 1 else 0,
                if (state.hookWebView) 1 else 0,
                state.nativePatchesJson,
                state.updatedAtEpochMs
            )
        )
        return cursor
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
