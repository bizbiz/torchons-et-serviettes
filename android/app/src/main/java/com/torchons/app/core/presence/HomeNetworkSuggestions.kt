package com.torchons.app.core.presence

import android.content.Context
import com.torchons.app.data.api.ApiService
import com.torchons.app.data.local.TokenManager
import com.torchons.app.data.model.TaskContextRef
import com.torchons.app.ui.common.OnlineResult
import com.torchons.app.ui.common.UserError
import com.torchons.app.ui.common.UserErrors
import com.torchons.app.ui.common.runOnline
import com.torchons.app.util.AbsenceFreeze
import com.torchons.app.util.HomePresencePolicy
import com.torchons.app.util.WifiHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/**
 * « Add this Wi-Fi to your home networks? », offered when a task that freezes during an absence
 * is validated while the phone is on a Wi-Fi that is not one of this member's home networks
 * (decision (e) of 2026-12-12, docs/architecture.fr.md § Urgence).
 *
 * TaskRepository calls [afterCompletion] on every successful validation, whatever the screen, and
 * the dialog host at the root of the app shows [pendingSsid]. « No » is remembered on the phone,
 * by network name: that network is never offered again. Dismissing without answering (back, tap
 * outside) offers it again at the next validation.
 */
@Singleton
class HomeNetworkSuggestions @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tokenManager: TokenManager,
    private val apiService: ApiService,
) {
    private val _pendingSsid = MutableStateFlow<String?>(null)

    /** The network on offer, or null. */
    val pendingSsid: StateFlow<String?> = _pendingSsid.asStateFlow()

    /**
     * Call after a validation went through. A validation dated in the past says nothing about the
     * network the phone is on now: only one dated today (or undated) can trigger the offer.
     */
    suspend fun afterCompletion(contexts: List<TaskContextRef>?, completedAt: String?) {
        try {
            if (contexts == null) return
            if (completedAt != null && completedAt.take(DATE_LENGTH) != LocalDate.now().toString()) return
            val ssid = WifiHelper.getCurrentSsid(context)
            val propose = HomePresencePolicy.shouldProposeNetwork(
                freezeEnabled = tokenManager.homeFreezeEnabledFlow.first(),
                taskFreezes = AbsenceFreeze.freezes(contexts),
                ssid = ssid,
                homeSsids = tokenManager.homeSsidsFlow.first(),
                declinedSsids = tokenManager.declinedHomeSsidsFlow.first(),
            )
            if (propose) _pendingSsid.value = ssid
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // an offer is never worth failing a validation
        }
    }

    /** « No »: this network is not offered again on this phone. */
    suspend fun decline() {
        val ssid = _pendingSsid.value ?: return
        _pendingSsid.value = null
        tokenManager.declineHomeSsid(ssid)
    }

    /** Back or tap outside: nothing is remembered, the next validation offers it again. */
    fun postpone() {
        _pendingSsid.value = null
    }

    /**
     * « Add »: PUT /api/settings `home_ssids`, the route of the household settings screen, with the
     * list the server holds plus this network (never the phone's copy alone, which may be behind).
     * Returns the error to show, or null.
     */
    suspend fun accept(): UserError? {
        val ssid = _pendingSsid.value ?: return null
        _pendingSsid.value = null
        val errorOf = { e: Throwable -> UserErrors.from(context, e) }
        val current = runOnline(errorOf) { apiService.getSettings() }
        if (current is OnlineResult.Failed) return current.error
        val known = ((current as OnlineResult.Done).body?.get("home_ssids") as? List<*>)
            .orEmpty().map { it.toString() }
        val updated = if (known.any { it.equals(ssid, ignoreCase = true) }) known else known + ssid
        val saved = runOnline(errorOf) { apiService.updateSettings(mapOf("home_ssids" to updated)) }
        if (saved is OnlineResult.Failed) return saved.error
        tokenManager.setHomeSsids(updated)
        return null
    }

    private companion object {
        /** `YYYY-MM-DD`, the day part of an ISO instant. */
        const val DATE_LENGTH = 10
    }
}
