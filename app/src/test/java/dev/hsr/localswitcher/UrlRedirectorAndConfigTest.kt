package dev.hsr.localswitcher

import dev.hsr.localswitcher.config.SwitcherConfigStore
import dev.hsr.localswitcher.xposed.UrlRedirector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlRedirectorAndConfigTest {

    @Test
    fun redirectsStarRailsDispatchAndPreservesPathAndQuery() {
        val raw = "https://global-prod-official-dispatch.starrails.com/query_dispatch?version=OSPRODWin4.7.0&t=123"
        val rewritten = UrlRedirector.rewriteIfMatched(raw, "http://127.0.0.1:21000")
        assertEquals(
            "http://127.0.0.1:21000/query_dispatch?version=OSPRODWin4.7.0&t=123",
            rewritten
        )
    }

    @Test
    fun redirectsCustomUserConfiguredDomainsWithoutHardcoding() {
        val raw = "https://dispatch.custom-game-example.net/query_gateway?uid=1"
        val rewritten = UrlRedirector.rewriteIfMatched(
            raw,
            "http://127.0.0.1:21000",
            domains = listOf("custom-game-example.net")
        )
        assertEquals(
            "http://127.0.0.1:21000/query_gateway?uid=1",
            rewritten
        )
        assertNull(
            UrlRedirector.rewriteIfMatched(
                "https://global-prod-official-dispatch.starrails.com/query_dispatch",
                "http://127.0.0.1:21000",
                domains = listOf("custom-game-example.net")
            )
        )
    }

    @Test
    fun parsesCustomCsvTokensAndNormalizesProbePath() {
        val tokens = SwitcherConfigStore.parseCsvTokens("pkg.one; pkg.two\npkg.one", "fallback")
        assertEquals(listOf("pkg.one", "pkg.two"), tokens)
        assertEquals("/health", SwitcherConfigStore.normalizeProbePath("health"))
    }

    @Test
    fun validatesNativePatchProfilesStrictly() {
        val validJson = """
            [
              {"name": "test_hook", "module": "libil2cpp.so", "rvaHex": "0x1A2B3C", "patchHex": "00 00 80 D2 C0 03 5F D6"}
            ]
        """.trimIndent()
        val parsed = SwitcherConfigStore.parseAndValidateNativePatches(validJson).getOrThrow()
        assertEquals(1, parsed.size)
        assertEquals(0x1A2B3CL, parsed[0].rvaAddress)
        assertEquals("000080D2C0035FD6", parsed[0].patchBytesHex)

        val invalidHex = """[{"name":"bad","module":"libil2cpp.so","rvaHex":"0x10","patchHex":"123"}]"""
        assertTrue(SwitcherConfigStore.parseAndValidateNativePatches(invalidHex).isFailure)
    }
}
