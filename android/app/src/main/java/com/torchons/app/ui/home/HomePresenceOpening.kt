package com.torchons.app.ui.home

import android.app.Application
import com.torchons.app.data.api.ApiService
import com.torchons.app.data.api.PresenceOpenApi
import com.torchons.app.data.local.TokenManager
import com.torchons.app.ui.common.OnlineResult
import com.torchons.app.ui.common.UserError
import com.torchons.app.ui.common.UserErrors
import com.torchons.app.ui.common.runOnline
import com.torchons.app.util.HomePresencePolicy
import com.torchons.app.util.WifiHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the home screen does about presence each time the app is opened, split out of
 * HomeViewModel (decisions of 2026-12-12, docs/architecture.fr.md § Urgence):
 *  - on the home Wi-Fi: the check-in (today is a present day, and the server may ask about the
 *    days before);
 *  - elsewhere, household freeze on: the open-check, which asks the same question without any
 *    Wi-Fi (the server writes nothing, it only raises the RESOLVE_PRESENCE prompt);
 *  - freeze on and the Wi-Fi name unreadable (no location permission): [showLocationWindow].
 * Both server calls end in [refresh], the prompt queue being read from the server.
 *
 * `internal` because HomeViewModel is its only user.
 */
internal class HomePresenceOpening(
    private val scope: CoroutineScope,
    private val application: Application,
    private val apiService: ApiService,
    private val presenceOpenApi: PresenceOpenApi,
    private val tokenManager: TokenManager,
    private val refresh: () -> Unit,
    private val onError: (UserError) -> Unit,
) {
    private val _showLocationWindow = MutableStateFlow(false)

    /** True while the « why we need your location » window is up. */
    val showLocationWindow: StateFlow<Boolean> = _showLocationWindow.asStateFlow()

    /** Called at every (re)opening of the home screen. Best effort: a failure is silent. */
    fun onOpen() {
        scope.launch {
            try {
                val freezeEnabled = currentFreezeEnabled()
                val homeSsids = tokenManager.homeSsidsFlow.first()
                val ssid = WifiHelper.getCurrentSsid(application)
                val atHomeWifi = ssid != null && homeSsids.any { it.equals(ssid, ignoreCase = true) }
                when {
                    atHomeWifi -> apiService.presenceCheckin()
                    freezeEnabled -> presenceOpenApi.openCheck()
                }
                _showLocationWindow.value =
                    HomePresencePolicy.needsLocationExplanation(freezeEnabled, WifiHelper.canReadSsid(application))
                if (atHomeWifi || freezeEnabled) refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // best effort: the next opening asks again
            }
        }
    }

    /** The household freeze switch: the server's answer, else the copy kept on the phone. */
    private suspend fun currentFreezeEnabled(): Boolean {
        val fromServer = runCatching {
            val response = apiService.getMyFoyers()
            if (response.isSuccessful) response.body()?.firstOrNull { it.isCurrent }?.homeFreezeEnabled else null
        }.getOrNull()
        if (fromServer != null) {
            tokenManager.setCurrentFoyerHomeFreezeEnabled(fromServer)
            return fromServer
        }
        return tokenManager.homeFreezeEnabledFlow.first()
    }

    /** Refusals in the system box so far: from [SETTINGS_AFTER_REFUSALS] the window sends to settings. */
    val locationRefusals: Flow<Int> = tokenManager.locationRefusalsFlow

    /** The member answered the system's permission box. Granted: read the network at once. */
    fun onLocationAnswered(granted: Boolean) {
        _showLocationWindow.value = false
        if (granted) {
            onOpen()
        } else {
            // Counted: from the second refusal Android stops showing its box. The window still
            // comes back at the next opening while the freeze is on.
            scope.launch { tokenManager.countLocationRefusal() }
        }
    }

    companion object {
        /** Android hides its permission box after two refusals (decided 2026-12-12). */
        const val SETTINGS_AFTER_REFUSALS = 2
    }

    /** « Not now » (back, tap outside): hidden until the next opening. */
    fun hideLocationWindow() {
        _showLocationWindow.value = false
    }

    /**
     * The switch of the window turned off, then « OK »: the freeze is cut for the WHOLE household
     * (`home_freeze_enabled` = false through PUT /foyers/{id}, the call of the household settings).
     * That route is admin-only: a plain member gets the refusal, said like any other, and the
     * window stays up.
     */
    fun disableHouseholdFreeze() {
        scope.launch {
            val foyerId = runCatching {
                apiService.getMyFoyers().body()?.firstOrNull { it.isCurrent }?.id
            }.getOrNull()
            if (foyerId == null) {
                onError(UserErrors.from(application, IllegalStateException("household not found")))
                return@launch
            }
            val result = runOnline(errorOf = { UserErrors.from(application, it) }) {
                apiService.updateFoyer(foyerId, mapOf("home_freeze_enabled" to false))
            }
            when (result) {
                is OnlineResult.Done -> {
                    tokenManager.setCurrentFoyerHomeFreezeEnabled(false)
                    _showLocationWindow.value = false
                    refresh()
                }
                is OnlineResult.Failed -> onError(result.error)
            }
        }
    }
}
