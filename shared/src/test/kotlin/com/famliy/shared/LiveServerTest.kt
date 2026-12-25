package com.famliy.shared

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Checks that the real project answers this client: address, key, function names and refusals.
 * Every request is refused before it changes anything. Skipped unless FAMLIY_LIVE_URL is set.
 */
class LiveServerTest {
    private val url = System.getenv("FAMLIY_LIVE_URL").orEmpty()
    private val client = SupabaseClient(url, System.getenv("FAMLIY_LIVE_KEY").orEmpty())
    private val stranger = "not-a-paired-device"

    @Before fun onlyWhenAsked() = assumeTrue(url.isNotEmpty())

    private fun refusal(request: () -> Unit): ApiException = assertThrows(ApiException::class.java) { request() }

    @Test fun `a stranger's phone is refused by every function`() {
        val child = ChildApi(client)
        val point = GeoPoint(33.3, 44.4, 5.0, 0)
        assertEquals("invalid_pairing_code", refusal { child.pair("AAAA-AAAA") }.code)
        assertEquals("device_not_paired", refusal { child.sync(stranger, "2026-01-01", emptyList(), false, false, false) }.code)
        assertEquals("device_not_paired", refusal { child.reportLocation(stranger, point) }.code)
        assertEquals("device_not_paired", refusal { child.stopLocation(stranger) }.code)
        assertEquals("device_not_paired", refusal { child.sendSos(stranger, 0, null) }.code)
        assertEquals("device_not_paired", refusal { child.sendSos(stranger, 0, point) }.code)
        assertEquals("device_not_paired", refusal { child.isSosAcknowledged(stranger, "00000000-0000-0000-0000-000000000000") }.code)
    }

    @Test fun `parent functions need an account`() {
        val refused = refusal { client.rpc("parent_overview", JsonObject(emptyMap())) }
        assertTrue("$refused", refused.status == 401 || refused.status == 403)
        val nobody = object : SessionStore {
            override fun load(): Session? = null
            override fun save(session: Session?) = error("must not sign in")
        }
        assertEquals("invalid_credentials", refusal { ParentApi(client, nobody).signIn("nobody@example.com", "wrong-password") }.code)
    }
}
