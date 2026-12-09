package dev.hsr.localswitcher.xposed

import java.net.URI

/**
 * Rewrites HoYoverse / Star Rail dispatch and SDK URLs to the configured local base URL.
 */
object UrlRedirector {
    private val TARGET_DOMAIN_SUFFIXES = listOf(
        ".hoyoverse.com",
        ".starrails.com",
        ".mihoyo.com",
        ".bhsr.com",
        ".hoyolab.com"
    )

    private val TARGET_EXACT_HOSTS = setOf(
        "hoyoverse.com",
        "starrails.com",
        "mihoyo.com",
        "bhsr.com"
    )

    fun shouldRedirectHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val normalized = host.lowercase()
        if (normalized in TARGET_EXACT_HOSTS) return true
        return TARGET_DOMAIN_SUFFIXES.any { normalized.endsWith(it) }
    }

    /**
     * Rewrites scheme/host/port of matching HoYoverse URLs to [targetBaseUrl] while keeping path and query.
     * Returns null when the input is not a matching remote endpoint or already points at local loopback.
     */
    fun rewriteIfMatched(rawUrl: String?, targetBaseUrl: String): String? {
        if (rawUrl.isNullOrBlank()) return null
        val parsed = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val host = parsed.host ?: return null
        if (!shouldRedirectHost(host)) return null

        val target = runCatching { URI(targetBaseUrl.trim()) }.getOrNull() ?: return null
        val targetScheme = target.scheme ?: "http"
        val targetHost = target.host ?: return null
        val targetPort = target.port
        val basePath = target.rawPath.orEmpty().trimEnd('/')

        val rawPath = parsed.rawPath.orEmpty()
        val combinedPath = if (basePath.isEmpty()) rawPath else "$basePath$rawPath"
        val rewritten = URI(
            targetScheme,
            parsed.rawUserInfo,
            targetHost,
            targetPort,
            combinedPath.ifEmpty { "/" },
            parsed.rawQuery,
            parsed.rawFragment
        )
        return rewritten.toASCIIString()
    }
}
