package com.famliy.child

import android.content.Context
import androidx.core.content.edit
import com.famliy.shared.ChildApi
import com.famliy.shared.PairedDevice
import com.famliy.shared.SupabaseClient
import java.time.LocalDate

val childApi: ChildApi by lazy { ChildApi(SupabaseClient(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY)) }

enum class SosState { NONE, SENDING, WAITING_FOR_NETWORK, SENT, SEEN }

/** The child device's own state, in app-private storage that is excluded from backups. */
class ChildStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("famliy_child", Context.MODE_PRIVATE)

    val token: String? get() = prefs.getString("token", null)
    val childName: String get() = prefs.getString("child_name", null).orEmpty()

    /** Nothing from before this day is ever sent. */
    val pairedOn: LocalDate?
        get() = prefs.getString("paired_on", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    var parentPhone: String?
        get() = prefs.getString("parent_phone", null)
        set(value) = prefs.edit { putString("parent_phone", value) }

    var locationSharing: Boolean
        get() = prefs.getBoolean("location_sharing", false)
        set(value) = prefs.edit {
            putBoolean("location_sharing", value)
            putBoolean("stop_pending", !value)
        }

    /** Sharing was turned off here, but the server has not confirmed removing the positions yet. */
    val stopPending: Boolean get() = prefs.getBoolean("stop_pending", false)
    fun stopConfirmed() = prefs.edit { putBoolean("stop_pending", false) }

    var lastSyncAt: Long
        get() = prefs.getLong("last_sync_at", 0L)
        set(value) = prefs.edit { putLong("last_sync_at", value) }

    val sosState: SosState
        get() = runCatching { SosState.valueOf(prefs.getString("sos_state", null).orEmpty()) }.getOrDefault(SosState.NONE)
    val sosId: String? get() = prefs.getString("sos_id", null)

    /** When the button was last pressed. */
    val sosAt: Long get() = prefs.getLong("sos_at", 0L)

    /** The press whose alert reached the server, with everything there is to say about the position. */
    var sosDoneAt: Long
        get() = prefs.getLong("sos_done_at", 0L)
        set(value) = prefs.edit { putLong("sos_done_at", value) }

    fun startSos(at: Long) = prefs.edit {
        putString("sos_state", SosState.SENDING.name)
        putString("sos_id", null)
        putLong("sos_at", at)
    }

    fun setSos(state: SosState, id: String? = sosId) = prefs.edit {
        putString("sos_state", state.name)
        putString("sos_id", id)
    }

    fun savePairing(device: PairedDevice) = prefs.edit {
        clear()
        putString("token", device.token)
        putString("child_name", device.childName)
        putString("parent_phone", device.parentPhone)
        putString("paired_on", LocalDate.now().toString())
    }

    fun clearPairing() = prefs.edit { clear() }
}

/** Daily notification counts, written by the listener service and read by the sync. */
object NotificationCounts {
    private const val FILE = "famliy_notification_counts"

    @Synchronized
    fun add(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val next = DailyCounts.fromJson(prefs.getString("days", null)).plusOne(LocalDate.now().toString(), packageName)
        prefs.edit { putString("days", next.toJson()) }
    }

    @Synchronized
    fun on(context: Context, day: LocalDate): Map<String, Int> =
        DailyCounts.fromJson(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("days", null)).on(day.toString())
}
