// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.runtime.Composable
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator

/**
 * Thin compatibility shim kept only because `:app` (`FaserfOverlayHost.kt`) retains an unused import.
 * Real Cinema navigation lives inside `UnifiedMediaVirtualAppScreen` (`FaserfMediaShell`).
 */
@Deprecated("Superseded by UnifiedMediaVirtualAppScreen inside FaserfMediaShell.")
@Composable
fun CinemaHubScreen(
    coordinator: CinemaSessionCoordinator,
    offlineStore: CinemaOfflineStore,
    initialItemId: String? = null,
    initialServerId: String? = null,
    onBackToLauncher: () -> Unit = {},
) {
    SeerrHubScreen(coordinator = coordinator, onOpenLocalItem = {})
}
