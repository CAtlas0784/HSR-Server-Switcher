package dev.hsr.localswitcher.xposed

import dev.hsr.localswitcher.config.SwitcherConfigStore
import dev.hsr.localswitcher.config.SwitcherState
import java.net.URI

/**
 * Rewrites remote game dispatch and SDK URLs matching the configured domain rules to the local base URL.
 */
object UrlRedirector {

    fun shouldRedirectHost(
        host: String?,
        domains: List<String> = SwitcherConfigStore.parseCsvTokens(null, SwitcherState.DEFAULT_DOMAINS_CSV)
    ): Boolean {
        if (host.isNullOrBlank()) return false
        val normalizedHost = host.lowercase()
        return domains.any { rawDomain ->
            val domain = rawDomain.trim().trimStart('.').lowercase()
            domain.isNotEmpty() && (normalizedHost == domain || normalizedHost.endsWith(".$domain"))
        }
    }

    /**
     * Rewrites scheme/host/port of matching endpoints to [targetBaseUrl] while keeping path and query.
     * Returns null when the input is not a matching domain or already points to the target host/port.
     */
    fun rewriteIfMatched(
        rawUrl: String?,
        targetBaseUrl: String,
        domains: List<String> = SwitcherConfigStore.parseCsvTokens(null, SwitcherState.DEFAULT_DOMAINS_CSV)
    ): String? {
        if (rawUrl.isNullOrBlank()) return null
        val parsed = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val host = parsed.host ?: return null
        if (!shouldRedirectHost(host, domains)) return null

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
