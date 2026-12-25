package com.famliy.shared

import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiTest {
    private class Call(val url: String, val headers: Map<String, String>, val body: String)

    private class FakeServer(private val answer: (Call) -> HttpResponse) : HttpTransport {
        val calls = mutableListOf<Call>()
        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
            val call = Call(url, headers, body)
            synchronized(calls) { calls += call }
            return answer(call)
        }
    }

    private class MemoryStore(var value: Session? = null) : SessionStore {
        override fun load() = value
        override fun save(session: Session?) { value = session }
    }

    private fun client(server: HttpTransport) = SupabaseClient("https://example.supabase.co/", "sb_publishable_x", server)
    private fun session(token: String = "old", expiresAt: Long = 10_000_000) = Session(token, "refresh-$token", expiresAt, "a@b.c")
    private val renewed = """{"access_token":"new","refresh_token":"refresh-new","expires_in":3600}"""

    @Test fun `an unconfigured build never touches the network`() {
        val server = FakeServer { error("must not be called") }
        val error = assertThrows(ApiException::class.java) { ChildApi(SupabaseClient("", "", server)).pair("X") }
        assertEquals("server_not_configured", error.code)
        assertThrows(ApiException::class.java) { ChildApi(SupabaseClient("http://plain.example", "k", server)).pair("X") }
    }

    @Test fun `the publishable key is sent only as apikey`() {
        val server = FakeServer { HttpResponse(200, """{"token":"t","child_name":"أحمد","parent_phone":null}""") }
        val device = ChildApi(client(server)).pair("ABCD-2345")
        assertEquals(PairedDevice("t", "أحمد", null), device)
        assertEquals("https://example.supabase.co/rest/v1/rpc/child_pair", server.calls.single().url)
        assertEquals("sb_publishable_x", server.calls.single().headers["apikey"])
        assertNull(server.calls.single().headers["Authorization"])
    }

    @Test fun `digits from an Arabic keyboard are understood`() {
        val server = FakeServer { HttpResponse(200, """{"token":"t","child_name":"x"}""") }
        ChildApi(client(server)).pair("AB٢٣-CD٤٥")
        assertTrue("AB23-CD45" in server.calls.single().body)
        assertEquals("+9647700000000", normalizedPhone(" +٩٦٤ (770) 000-0000 "))
        assertNull(normalizedPhone("my phone"))
        assertNull(normalizedPhone(""))
    }

    @Test fun `overview is parsed including missing values`() {
        val server = FakeServer {
            HttpResponse(200, """[{"id":"1","name":"أحمد","paired":true,"last_seen_at":5,"location_sharing":true,
                "usage_access":false,"notification_access":true,
                "location":{"latitude":33.3,"longitude":44.4,"accuracy_m":null,"recorded_at":4},
                "open_sos":[{"id":"s","created_at":3,"location":null}]},
                {"id":"2","name":"سارة","paired":false,"last_seen_at":null,"location":null,"open_sos":[]}]""")
        }
        val children = ParentApi(client(server), MemoryStore(session())) { 0 }.children()
        assertEquals(GeoPoint(33.3, 44.4, null, 4), children[0].location)
        assertEquals(listOf(SosAlert("s", 3, null)), children[0].openSos)
        assertNull(children[1].lastSeenAt)
        assertFalse(children[1].paired)
        assertEquals("Bearer old", server.calls.single().headers["Authorization"])
    }

    @Test fun `an expired session is renewed before the call`() {
        val store = MemoryStore(session(expiresAt = 1_000))
        val server = FakeServer { if ("/auth/" in it.url) HttpResponse(200, renewed) else HttpResponse(200, "[]") }
        ParentApi(client(server), store) { 5_000 }.children()
        assertEquals(2, server.calls.size)
        assertEquals("Bearer new", server.calls[1].headers["Authorization"])
        assertEquals("refresh-new", store.value?.refreshToken)
        assertEquals("a@b.c", store.value?.email)
    }

    @Test fun `a rejected token is renewed once and the call repeated`() {
        val server = FakeServer {
            when {
                "/auth/" in it.url -> HttpResponse(200, renewed)
                it.headers["Authorization"] == "Bearer new" -> HttpResponse(200, "[]")
                else -> HttpResponse(401, """{"code":"PGRST303","message":"JWT expired"}""")
            }
        }
        assertTrue(ParentApi(client(server), MemoryStore(session())) { 0 }.children().isEmpty())
        assertEquals(3, server.calls.size)
    }

    @Test fun `simultaneous calls use the refresh token once`() {
        val server = FakeServer { if ("/auth/" in it.url) { Thread.sleep(50); HttpResponse(200, renewed) } else HttpResponse(200, "[]") }
        val api = ParentApi(client(server), MemoryStore(session(expiresAt = 0))) { 5_000 }
        (1..6).map { Thread { api.children() }.apply { start() } }.forEach(Thread::join)
        assertEquals(1, server.calls.count { "/auth/" in it.url })
    }

    @Test fun `only a refusal signs the parent out`() {
        val offline = MemoryStore(session(expiresAt = 0))
        assertThrows(IOException::class.java) {
            ParentApi(client { _, _, _ -> throw IOException("offline") }, offline) { 5_000 }.children()
        }
        assertEquals("old", offline.value?.accessToken)

        val faulty = MemoryStore(session(expiresAt = 0))
        assertThrows(ApiException::class.java) {
            ParentApi(client { _, _, _ -> HttpResponse(503, "") }, faulty) { 5_000 }.children()
        }
        assertEquals("old", faulty.value?.accessToken)

        val refused = MemoryStore(session(expiresAt = 0))
        val error = assertThrows(ApiException::class.java) {
            ParentApi(client { _, _, _ -> HttpResponse(400, """{"error_code":"refresh_token_not_found"}""") }, refused) { 5_000 }.children()
        }
        assertEquals("not_signed_in", error.code)
        assertNull(refused.value)
    }

    @Test fun `sign up reports whether the email must be confirmed`() {
        val store = MemoryStore()
        assertFalse(ParentApi(client { _, _, _ -> HttpResponse(200, """{"id":"u","email":"a@b.c"}""") }, store).signUp("a@b.c", "password1"))
        assertNull(store.value)
        assertTrue(ParentApi(client { _, _, _ -> HttpResponse(200, renewed) }, store).signUp(" a@b.c ", "password1"))
        assertEquals("a@b.c", store.value?.email)
        val taken = assertThrows(ApiException::class.java) {
            ParentApi(client { _, _, _ -> HttpResponse(200, """{"id":"u","identities":[]}""") }, store).signUp("a@b.c", "password1")
        }
        assertEquals("user_already_exists", taken.code)
    }

    @Test fun `sync carries totals only and is limited in size`() {
        val server = FakeServer { HttpResponse(200, """{"ok":true,"parent_phone":"+964770"}""") }
        val apps = (1..400).map { AppActivity("app$it", "App $it", minutes = it, notifications = 1) }
        assertEquals("+964770", ChildApi(client(server)).sync("t", "2026-12-25", apps, true, true, false))
        val body = Json.parseToJsonElement(server.calls.single().body).jsonObject
        val sent = body.getValue("p_activity").objects()
        assertEquals(300, sent.size)
        assertEquals("app400", sent.first().string("package"))
        assertEquals(setOf("package", "label", "minutes", "notifications"), sent.first().keys)
    }

    @Test fun `every failure has readable text`() {
        val html = assertThrows(ApiException::class.java) {
            ChildApi(client { _, _, _ -> HttpResponse(200, "<html>login to wifi</html>") }).pair("X")
        }
        assertEquals("unexpected_response", html.code)
        assertEquals("لا يوجد اتصال بالخادم. تحقق من الإنترنت.", arabicMessage(IOException("x")))
        assertEquals("الرمز غير صحيح أو انتهت صلاحيته. اطلب رمزاً جديداً.", arabicMessage(ApiException("invalid_pairing_code", 400)))
    }

    private fun client(answer: (String, Map<String, String>, String) -> HttpResponse) = client(HttpTransport(answer))
}
