// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

sealed interface EcosystemOverlay {
    data object None : EcosystemOverlay
    data object LauncherThreeWay : EcosystemOverlay
    data object HermesAgent : EcosystemOverlay
    data class Media(val initialTab: String? = null, val initialItemId: String? = null, val serverId: String? = null, val initialVideoId: String? = null) : EcosystemOverlay
    data class Cinema(val initialItemId: String? = null, val serverId: String? = null) : EcosystemOverlay
    data object Music : EcosystemOverlay
    data class Shorts(
        val initialUrlOrId: String? = null,
        val initialProvider: String? = null,
        val initialTab: String? = null,
    ) : EcosystemOverlay
    data class Video(val initialVideoId: String? = null, val finishOnEnded: Boolean = false) : EcosystemOverlay
    data object MediaHub : EcosystemOverlay
    data class LauncherSettings(
        val initialSectionId: String? = null,
        val initialEntryId: String? = null,
    ) : EcosystemOverlay
    data object WallpaperAndStyle : EcosystemOverlay
    data class HomeChannelsManager(val initialChannelId: String? = null) : EcosystemOverlay
    data object QrSsoLogin : EcosystemOverlay
    data object SetupWizard : EcosystemOverlay
    data class AppUpdated(val previousVersion: String) : EcosystemOverlay
    data object UpdateAvailable : EcosystemOverlay
    data object TvRemote : EcosystemOverlay
    data class PcRemote(val host: String? = null) : EcosystemOverlay
    data object Updates : EcosystemOverlay
    data object PrivateDns : EcosystemOverlay
    data object IntegrationsHub : EcosystemOverlay
    data object Tailscale : EcosystemOverlay
    data object DbfDepartures : EcosystemOverlay
    data object NotificationBlocker : EcosystemOverlay
    data class AiNotificationHub(val initialClusterKey: String? = null) : EcosystemOverlay
    data object RoutineStudio : EcosystemOverlay
    data object IssueReporter : EcosystemOverlay
    data object PwaManager : EcosystemOverlay
    data class HaHybridApp(val appId: String) : EcosystemOverlay
    data object HaAppBuilder : EcosystemOverlay
    data class Agents(val entryId: String? = null, val sessionId: String? = null) : EcosystemOverlay
    data class StoreAndPlugins(
        val initialTab: String? = null,
        val initialAppId: String? = null,
        val initialPluginSlug: String? = null,
    ) : EcosystemOverlay
    data object StreamingHub : EcosystemOverlay
    data class MessagingHub(val initialThreadId: String? = null) : EcosystemOverlay
    data class GoogleHome(val initialFocusId: String? = null, val initialKind: String? = null) : EcosystemOverlay
    data class VirtualAndroid(val initialPackage: String? = null, val initialTab: String? = null) : EcosystemOverlay
    data class NexScore(val initialGameId: String? = null, val initialRoomCode: String? = null) : EcosystemOverlay
    data class VirtualApp(val appId: String) : EcosystemOverlay
}
