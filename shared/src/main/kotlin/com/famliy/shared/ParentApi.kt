package com.famliy.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

interface SessionStore {
    fun load(): Session?
    fun save(session: Session?)
}

/** Everything the parent app can do. Renews the sign-in session when it runs out. */
class ParentApi(
    private val client: SupabaseClient,
    private val sessions: SessionStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    val isConfigured: Boolean get() = client.isConfigured
    fun session(): Session? = sessions.load()

    /** Returns false when the account was created but the email address must be confirmed first. */
    fun signUp(email: String, password: String): Boolean {
        val response = client.auth("signup", credentials(email, password))
        // Supabase does not say that an address is taken: it answers as usual, sends no email and
        // leaves this list empty.
        if ((response["identities"] as? JsonArray)?.isEmpty() == true) throw ApiException("user_already_exists", 422)
        if (response.string("access_token") == null) return false
        saveSession(response, email)
        return true
    }

    fun signIn(email: String, password: String) {
        saveSession(client.auth("token?grant_type=password", credentials(email, password)), email)
    }

    fun signOut() = synchronized(lock) { sessions.save(null) }

    fun children(): List<ChildStatus> = call("parent_overview").objects().map { it.toChildStatus() }

    fun addChild(name: String, parentPhone: String): String = call("parent_add_child") {
        put("p_name", name.trim())
        put("p_phone", parentPhone.trim().ifEmpty { null })
    }.asObject().required("id")

    fun createPairingCode(childId: String): PairingCode {
        val result = call("parent_create_pairing_code") { put("p_child_id", childId) }.asObject()
        return PairingCode(result.required("code"), result.long("expires_at") ?: 0L)
    }

    /** [day] is an ISO date such as 2026-12-25. */
    fun activity(childId: String, day: String): List<AppActivity> = call("parent_activity") {
        put("p_child_id", childId)
        put("p_day", day)
    }.objects().map { it.toAppActivity() }

    fun acknowledgeSos(sosId: String) {
        call("parent_acknowledge_sos") { put("p_sos_id", sosId) }
    }

    fun removeChild(childId: String) {
        call("parent_remove_child") { put("p_child_id", childId) }
    }

    private fun call(
        function: String,
        arguments: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
    ): JsonElement {
        val body = buildJsonObject(arguments)
        val session = freshSession(rejectedToken = null)
        return try {
            client.rpc(function, body, session.accessToken)
        } catch (e: ApiException) {
            if (e.status != 401) throw e
            client.rpc(function, body, freshSession(rejectedToken = session.accessToken).accessToken)
        }
    }

    /**
     * A refresh token works once, so only one thread may use it. A second thread arriving with
     * the same rejected token finds the session already renewed and uses that.
     */
    private fun freshSession(rejectedToken: String?): Session = synchronized(lock) {
        val current = sessions.load() ?: throw ApiException("not_signed_in", 401)
        val stillGood = current.expiresAt - now() > 60_000 && current.accessToken != rejectedToken
        if (stillGood) return current
        try {
            val body = buildJsonObject { put("refresh_token", current.refreshToken) }
            saveSession(client.auth("token?grant_type=refresh_token", body), current.email)
        } catch (e: ApiException) {
            // Only a refusal ends the session. A server fault or no network must not sign anyone out.
            if (e.status !in listOf(400, 401, 403)) throw e
            sessions.save(null)
            throw ApiException("not_signed_in", 401)
        }
    }

    private fun saveSession(response: JsonObject, email: String): Session {
        val session = Session(
            accessToken = response.required("access_token"),
            refreshToken = response.required("refresh_token"),
            expiresAt = now() + (response.long("expires_in") ?: 3600L) * 1000,
            email = email.trim(),
        )
        synchronized(lock) { sessions.save(session) }
        return session
    }

    private fun credentials(email: String, password: String) = buildJsonObject {
        put("email", email.trim())
        put("password", password)
    }
}
