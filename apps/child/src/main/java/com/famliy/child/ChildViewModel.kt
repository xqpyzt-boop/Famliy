package com.famliy.child

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.famliy.shared.AppActivity
import com.famliy.shared.arabicMessage
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChildUi(
    val paired: Boolean = false,
    val name: String = "",
    val parentPhone: String? = null,
    val sharing: Boolean = false,
    val location: Boolean = false,
    val backgroundLocation: Boolean = false,
    val runsInBackground: Boolean = false,
    val notificationAccess: Boolean = false,
    val usageAccess: Boolean = false,
    val lastSyncAt: Long = 0L,
    val sos: SosState = SosState.NONE,
    val sosAt: Long = 0L,
    val activity: List<AppActivity> = emptyList(),
    /** Part of the state so that "5 minutes ago" keeps counting while nothing else changes. */
    val now: Long = 0L,
)

class ChildViewModel(application: Application) : AndroidViewModel(application) {
    private val store = ChildStore(application)
    private val device = DeviceReader(application)

    var ui by mutableStateOf(readState(emptyList()))
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    private fun readState(activity: List<AppActivity>) = ChildUi(
        paired = store.token != null,
        name = store.childName,
        parentPhone = store.parentPhone,
        sharing = store.locationSharing,
        location = device.hasLocation,
        backgroundLocation = device.hasBackgroundLocation,
        runsInBackground = device.runsInBackground,
        notificationAccess = device.hasNotificationAccess,
        usageAccess = device.hasUsageAccess,
        lastSyncAt = store.lastSyncAt,
        sos = store.sosState,
        sosAt = store.sosAt,
        activity = activity,
        now = System.currentTimeMillis(),
    )

    /** Cheap: stored values and permissions only. */
    fun refresh() {
        ui = readState(ui.activity)
    }

    fun pair(code: String) = background {
        store.savePairing(childApi.pair(code))
        ChildSync.schedule(getApplication())
        ChildSync.run(getApplication())
    }

    private var syncAgain = false

    fun sync() {
        // A change made during a sync, such as turning sharing off, is sent right after it.
        if (busy) syncAgain = true
        else background { ChildSync.run(getApplication())?.let { throw it } }
    }

    /** Called once a permission is in place; turning sharing off needs no permission. */
    fun setSharing(on: Boolean) {
        store.locationSharing = on
        SharingNotice.update(getApplication())
        refresh()
        sync()
    }

    fun sendSos() {
        ChildSync.startSos(getApplication())
        refresh()
    }

    private var checkingSos = false

    /** While the screen is open, tells the child as soon as the parent has seen the alert. */
    fun checkSos() {
        val token = store.token
        val id = store.sosId
        if (checkingSos || token == null || id == null || store.sosState != SosState.SENT) return
        checkingSos = true
        viewModelScope.launch {
            val seen = withContext(Dispatchers.IO) {
                try {
                    childApi.isSosAcknowledged(token, id)
                } catch (_: IOException) {
                    false // Asked again in a few seconds.
                }
            }
            if (seen && store.sosId == id) store.setSos(SosState.SEEN)
            checkingSos = false
            refresh()
        }
    }

    private fun background(work: () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            val activity = withContext(Dispatchers.IO) {
                try {
                    work()
                } catch (e: IOException) {
                    message = arabicMessage(e)
                }
                if (store.token != null) device.activity(LocalDate.now()) else emptyList()
            }
            ui = readState(activity)
            busy = false
            if (syncAgain) {
                syncAgain = false
                if (ui.paired) sync()
            }
        }
    }
}
