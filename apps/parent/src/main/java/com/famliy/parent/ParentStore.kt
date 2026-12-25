package com.famliy.parent

import android.content.Context
import androidx.core.content.edit
import com.famliy.shared.ParentApi
import com.famliy.shared.Session
import com.famliy.shared.SessionStore
import com.famliy.shared.SupabaseClient

/** Sign-in session in app-private storage that is excluded from backups. The password is never stored. */
class ParentStore(context: Context) : SessionStore {
    private val prefs = context.applicationContext.getSharedPreferences("famliy_parent", Context.MODE_PRIVATE)

    override fun load(): Session? {
        return Session(
            accessToken = prefs.getString("access_token", null) ?: return null,
            refreshToken = prefs.getString("refresh_token", null) ?: return null,
            expiresAt = prefs.getLong("expires_at", 0L),
            email = prefs.getString("email", null).orEmpty(),
        )
    }

    override fun save(session: Session?) {
        // Written before returning: a refresh token works once, so losing the new one signs the parent out.
        prefs.edit(commit = true) {
            clear()
            if (session != null) {
                putString("access_token", session.accessToken)
                putString("refresh_token", session.refreshToken)
                putLong("expires_at", session.expiresAt)
                putString("email", session.email)
            }
        }
    }
}

/** One instance per process, because renewing the session must not happen twice at once. */
object Api {
    @Volatile private var instance: ParentApi? = null

    fun get(context: Context): ParentApi = instance ?: synchronized(this) {
        instance ?: ParentApi(
            SupabaseClient(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY),
            ParentStore(context),
        ).also { instance = it }
    }
}
