// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import de.faserf.remotecontrol.ApprovalMode
import de.faserf.remotecontrol.RemoteError
import de.faserf.remotecontrol.RemoteTier

/** Maps typed [RemoteError] failures to user-facing [PcRemoteBanner] notices. */
internal fun mapRemoteErrorToBanner(error: RemoteError, actionLabel: String): PcRemoteBanner = when (error) {
    is RemoteError.ApprovalRequired -> {
        val tierText = when (error.tier) {
            RemoteTier.TIER_2_PRIVILEGED -> "Tier 2 (Privileged)"
            RemoteTier.TIER_1_INTERACTIVE -> "Tier 1 (Interactive)"
            RemoteTier.TIER_0_READ -> "Tier 0 (Read)"
            null -> "Protected tier"
        }
        val modeText = when (error.mode) {
            ApprovalMode.TELEGRAM_APPROVAL -> "Approve this action in Telegram on the host policy gate."
            ApprovalMode.LOCAL_PROMPT -> "Action was denied at the local Windows PC prompt."
            ApprovalMode.DISABLED -> "This capability is disabled in the PC companion policy."
            ApprovalMode.PAIRED_TOKEN, null -> "Approval is required on the Windows PC before running this."
        }
        PcRemoteBanner(
            severity = BannerSeverity.WARNING,
            title = "Approval required · $actionLabel",
            message = "$tierText: $modeText",
            isApprovalRequired = true,
        )
    }
    is RemoteError.KillSwitchActive -> PcRemoteBanner(
        severity = BannerSeverity.ERROR,
        title = "Kill switch active · $actionLabel",
        message = "Remote actions are halted on the Windows PC. Disable the kill switch on the host to resume.",
        isKillSwitch = true,
    )
    is RemoteError.Unauthorized -> PcRemoteBanner(
        severity = BannerSeverity.ERROR,
        title = "Pairing expired or unauthorized",
        message = "Re-pair this device using the 6-digit PIN shown on the Windows PC.",
        isUnauthorized = true,
    )
    is RemoteError.NetworkError -> PcRemoteBanner(
        severity = BannerSeverity.ERROR,
        title = "PC unreachable · $actionLabel",
        message = error.message.ifBlank { "Check that the Windows PC Companion is running on the network." },
    )
    is RemoteError.BadResponse -> PcRemoteBanner(
        severity = BannerSeverity.ERROR,
        title = "Request failed · $actionLabel",
        message = "HTTP ${error.httpCode}: ${error.message}",
    )
}
