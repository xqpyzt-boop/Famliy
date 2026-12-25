package com.famliy.parent

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.famliy.shared.ApiException
import com.famliy.shared.AppActivity
import com.famliy.shared.ChildStatus
import com.famliy.shared.PairingCode
import com.famliy.shared.arabicMessage
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Notice(val text: String, val isError: Boolean)

data class ParentUi(
    val signedIn: Boolean,
    val configured: Boolean,
    val email: String = "",
    val busy: Boolean = false,
    /** Result of the last action the parent took. */
    val message: Notice? = null,
    /** Why the shown data may be out of date. */
    val refreshError: Notice? = null,
    /** Null until the first answer from the server. */
    val children: List<ChildStatus>? = null,
    val selectedId: String? = null,
    val activity: List<AppActivity>? = null,
    val code: PairingCode? = null,
    /**
     * Part of the state so that "5 minutes ago" keeps counting while nothing else changes. Without
     * it, a phone that went silent would go on being shown as just seen.
     */
    val now: Long = System.currentTimeMillis(),
) {
    val selected: ChildStatus? get() = children?.firstOrNull { it.id == selectedId }
}

class ParentViewModel(application: Application) : AndroidViewModel(application) {
    private val api = Api.get(application)

    var ui by mutableStateOf(signedInState())
        private set

    private fun signedInState() =
        ParentUi(signedIn = api.session() != null, configured = api.isConfigured, email = api.session()?.email.orEmpty())

    fun signIn(email: String, password: String) = act {
        api.signIn(email, password)
        null
    }

    fun signUp(email: String, password: String) = act {
        if (api.signUp(email, password)) null
        else "أُنشئ الحساب. اضغط رابط التأكيد في بريدك، ثم سجّل الدخول هنا. لا تقلق إن فتح الرابط صفحة لا تعمل، فالتأكيد يكون قد تم."
    }

    fun signOut() {
        api.signOut()
        SosNotifier.stop(getApplication())
        ui = signedInState()
    }

    fun addChild(name: String, phone: String) = act {
        val id = api.addChild(name, phone)
        val code = api.createPairingCode(id)
        withContext(Dispatchers.Main) { ui = ui.copy(selectedId = id, activity = null, code = code) }
        null
    }

    fun createCode(childId: String) = act {
        val code = api.createPairingCode(childId)
        withContext(Dispatchers.Main) { ui = ui.copy(code = code) }
        null
    }

    fun acknowledge(sosId: String) = act {
        api.acknowledgeSos(sosId)
        null
    }

    fun removeChild(childId: String) = act {
        api.removeChild(childId)
        withContext(Dispatchers.Main) { select(null) }
        null
    }

    fun select(childId: String?) {
        ui = ui.copy(selectedId = childId, activity = null, code = null, message = null)
        if (childId != null) viewModelScope.launch { refresh() }
    }

    /** Reloads what is on screen. Never clears data already shown when the network fails. */
    suspend fun refresh() {
        if (api.session() == null) return
        val childId = ui.selectedId
        try {
            val (children, activity) = withContext(Dispatchers.IO) {
                val children = api.children()
                SosNotifier.update(getApplication(), children, open = true)
                val known = children.any { it.id == childId }
                children to if (childId != null && known) api.activity(childId, LocalDate.now().toString()) else null
            }
            if (api.session() == null) return // Signed out while waiting.
            ui = ui.copy(
                children = children,
                activity = if (ui.selectedId == childId) activity else ui.activity,
                code = ui.code?.takeIf { it.expiresAt > System.currentTimeMillis() && !pairedSinceLastLook(children) },
                refreshError = null,
                now = System.currentTimeMillis(),
            )
        } catch (e: IOException) {
            showFailure(e) { copy(refreshError = it, now = System.currentTimeMillis()) }
        }
    }

    /** The code on screen has done its job once a phone has used it. */
    private fun pairedSinceLastLook(latest: List<ChildStatus>): Boolean {
        val before = ui.selected ?: return false
        return latest.any { it.id == before.id && it.pairedAt != before.pairedAt }
    }

    /** Runs one action of the parent. [work] may return something to tell them afterwards. */
    private fun act(work: suspend () -> String?) {
        if (ui.busy) return
        ui = ui.copy(busy = true, message = null)
        viewModelScope.launch {
            try {
                val notice = withContext(Dispatchers.IO) { work() }
                val session = api.session()
                ui = ui.copy(
                    signedIn = session != null,
                    email = session?.email.orEmpty(),
                    message = notice?.let { Notice(it, isError = false) },
                )
                if (session != null) {
                    SosNotifier.schedule(getApplication())
                    refresh()
                }
            } catch (e: IOException) {
                showFailure(e) { copy(message = it) }
            }
            ui = ui.copy(busy = false)
        }
    }

    private fun showFailure(error: IOException, show: ParentUi.(Notice) -> ParentUi) {
        val signedOut = error is ApiException && error.code == "not_signed_in"
        val notice = Notice(arabicMessage(error), isError = true)
        ui = if (signedOut) signedInState().copy(message = notice) else ui.show(notice)
    }
}
