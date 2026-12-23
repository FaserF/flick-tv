package de.faserf.pluginstore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Adaptive entrypoint for the SmartHome Launcher Store (`faserf-app://store`).
 * Strictly renders [PluginStoreTvScreen] when [isTv] or [tvOnly] is true.
 */
@Composable
fun PluginStoreAdaptiveHost(
    controller: PluginStoreController,
    isTv: Boolean,
    tvOnly: Boolean = false,
    onBackHome: () -> Unit,
    onExportedJson: (slug: String, json: String) -> Unit = { _, _ -> },
    topContentInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val state by controller.uiState.collectAsState()
    val scope = rememberCoroutineScope()

    val onRefreshAudio: () -> Unit = { scope.launch { controller.refreshLiveAudioExtensions() } }
    val onToggleAudio: (String, Boolean) -> Unit = { id, en -> scope.launch { controller.toggleLiveAudioExtension(id, en) } }
    val onAddRepo: (String) -> Unit = { url -> scope.launch { controller.addGitHubRepository(url) } }
    val onGenerateAi: (String) -> Unit = { prompt -> scope.launch { controller.generatePluginWithAi(prompt) } }
    val onPersonalizeAi: (String, String) -> Unit = { slug, prompt -> scope.launch { controller.personalizePluginWithAi(slug, prompt) } }
    val onExportConfig: (String) -> Unit = { slug ->
        controller.exportPluginConfigJson(slug, includeSecrets = false)?.let { json ->
            onExportedJson(slug, json)
        }
    }

    if (isTv || tvOnly) {
        PluginStoreTvScreen(
            state = state,
            onSelectTab = controller::selectTab,
            onSelectPlugin = controller::selectPlugin,
            onTogglePluginEnabled = controller::setEnabled,
            onSavePluginConfig = { slug, opts, secrets -> controller.savePluginConfig(slug, opts, secrets) },
            onResetPluginConfig = { slug -> controller.resetPluginToDefaults(slug) },
            onExportPluginConfig = onExportConfig,
            onUninstallPlugin = { slug -> controller.uninstallPlugin(slug) },
            onRefreshAudioExtensions = onRefreshAudio,
            onToggleAudioExtension = onToggleAudio,
            onAddGitHubRepo = onAddRepo,
            onRequestInstallRemote = controller::requestInstallRemotePackage,
            onConfirmPendingInstall = controller::confirmPendingInstall,
            onDismissPendingInstall = controller::dismissPendingInstall,
            onGenerateAiPlugin = onGenerateAi,
            onPersonalizeAiPlugin = onPersonalizeAi,
            onInstallGeneratedAiBundle = { controller.installGeneratedBundle() },
            onExportGeneratedAiZip = { controller.exportGeneratedBundleZip() },
            onBackHome = onBackHome,
            topContentInset = topContentInset,
            modifier = modifier,
        )
    } else {
        PluginStorePhoneScreen(
            state = state,
            onSelectTab = controller::selectTab,
            onSelectPlugin = controller::selectPlugin,
            onTogglePluginEnabled = controller::setEnabled,
            onSavePluginConfig = { slug, opts, secrets -> controller.savePluginConfig(slug, opts, secrets) },
            onResetPluginConfig = { slug -> controller.resetPluginToDefaults(slug) },
            onExportPluginConfig = onExportConfig,
            onUninstallPlugin = { slug -> controller.uninstallPlugin(slug) },
            onRefreshAudioExtensions = onRefreshAudio,
            onToggleAudioExtension = onToggleAudio,
            onAddGitHubRepo = onAddRepo,
            onRequestInstallRemote = controller::requestInstallRemotePackage,
            onConfirmPendingInstall = controller::confirmPendingInstall,
            onDismissPendingInstall = controller::dismissPendingInstall,
            onGenerateAiPlugin = onGenerateAi,
            onPersonalizeAiPlugin = onPersonalizeAi,
            onInstallGeneratedAiBundle = { controller.installGeneratedBundle() },
            onExportGeneratedAiZip = { controller.exportGeneratedBundleZip() },
            onBackHome = onBackHome,
            modifier = modifier,
        )
    }
}
