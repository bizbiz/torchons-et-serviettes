package com.torchons.app.util

/**
 * The two decisions of the home-presence prompts, pure so a plain JUnit test covers them
 * (HomePresencePolicyTest). Decided with Quentin on 2026-12-12.
 */
object HomePresencePolicy {

    /**
     * The window that explains why the app wants the location permission: the household freeze is
     * on and the phone cannot read the Wi-Fi name. It comes back at EVERY opening while both hold
     * (a refusal in the system box does not silence it, a switched-off freeze does).
     */
    fun needsLocationExplanation(freezeEnabled: Boolean, canReadSsid: Boolean): Boolean =
        freezeEnabled && !canReadSsid

    /**
     * Offer to add the Wi-Fi the phone is on as a home network: a task that freezes was just
     * validated, the household freeze is on, the name is readable, it is not one of this member's
     * home networks and the member has not said "no" to it before (per name, case-insensitive).
     */
    fun shouldProposeNetwork(
        freezeEnabled: Boolean,
        taskFreezes: Boolean,
        ssid: String?,
        homeSsids: Collection<String>,
        declinedSsids: Collection<String>,
    ): Boolean {
        if (!freezeEnabled || !taskFreezes || ssid.isNullOrBlank()) return false
        return homeSsids.none { it.equals(ssid, ignoreCase = true) } &&
            declinedSsids.none { it.equals(ssid, ignoreCase = true) }
    }
}
