package com.torchons.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two decisions of the home-presence prompts (decisions (d) and (e) of 2026-12-12).
 *
 * PATHS that ask the member something about presence:
 *   (1) the location window at app opening (HomePresenceOpening) ........ COVERED by
 *       needsLocationExplanation (every combination of the two inputs)
 *   (2) the « add this Wi-Fi » offer after a validation (HomeNetworkSuggestions, called by
 *       TaskRepository.completeTask and completeTaskCollective) ........ COVERED by
 *       shouldProposeNetwork
 * non couvert : la fenêtre et la boîte de permission elles-mêmes (rendu Compose et boîte système),
 * le stockage du « non » dans DataStore et la lecture réelle du SSID, qui lisent l'état d'Android :
 * à constater sur le téléphone.
 */
class HomePresencePolicyTest {

    @Test
    fun `the location window shows only when the freeze is on and the name cannot be read`() {
        assertTrue(HomePresencePolicy.needsLocationExplanation(freezeEnabled = true, canReadSsid = false))
        assertFalse(HomePresencePolicy.needsLocationExplanation(freezeEnabled = true, canReadSsid = true))
        // Freeze switched off (for example by the window's own switch): never asked again.
        assertFalse(HomePresencePolicy.needsLocationExplanation(freezeEnabled = false, canReadSsid = false))
        assertFalse(HomePresencePolicy.needsLocationExplanation(freezeEnabled = false, canReadSsid = true))
    }

    private fun propose(
        freeze: Boolean = true,
        taskFreezes: Boolean = true,
        ssid: String? = "Cafe",
        home: List<String> = listOf("Maison"),
        declined: List<String> = emptyList(),
    ) = HomePresencePolicy.shouldProposeNetwork(freeze, taskFreezes, ssid, home, declined)

    @Test
    fun `an unknown network is offered when a freezing task is validated`() {
        assertTrue(propose())
        // No home network at all yet: still offered.
        assertTrue(propose(home = emptyList()))
    }

    @Test
    fun `nothing is offered without a freezing task, a freeze or a readable name`() {
        assertFalse(propose(taskFreezes = false))
        assertFalse(propose(freeze = false))
        assertFalse(propose(ssid = null))
        assertFalse(propose(ssid = " "))
    }

    @Test
    fun `a home network is not offered again, whatever its case`() {
        assertFalse(propose(ssid = "maison"))
        assertFalse(propose(ssid = "MAISON"))
    }

    @Test
    fun `a declined network is never offered again, whatever its case`() {
        assertFalse(propose(declined = listOf("cafe")))
        assertFalse(propose(ssid = "CAFE", declined = listOf("cafe")))
        // Declining one network says nothing about another.
        assertTrue(propose(ssid = "Gare", declined = listOf("cafe")))
    }
}
