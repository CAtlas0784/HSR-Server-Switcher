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
    fun redirectsHoyoverseSdkEndpoints() {
        val raw = "https://hk4e-sdk-os.hoyoverse.com/hkrpg_global/mdk/shield/api/login"
        val rewritten = UrlRedirector.rewriteIfMatched(raw, "http://192.168.1.50:21000")
        assertEquals(
            "http://192.168.1.50:21000/hkrpg_global/mdk/shield/api/login",
            rewritten
        )
    }

    @Test
    fun leavesNonHoyoverseUrlsUntouched() {
        assertNull(UrlRedirector.rewriteIfMatched("https://example.com/api", "http://127.0.0.1:21000"))
        assertNull(UrlRedirector.rewriteIfMatched("http://127.0.0.1:21000/query_dispatch", "http://127.0.0.1:21000"))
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
