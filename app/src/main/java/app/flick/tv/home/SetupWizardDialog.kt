// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import app.flick.tv.BuildConfig
import app.flick.tv.R
import app.flick.tv.automation.inspectLauncherPermissions
import app.flick.tv.automation.launcherAccessibilityComponent
import app.flick.tv.automation.launcherNotificationListenerComponent
import app.flick.tv.automation.rememberLauncherPermissionRequester
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.settingsui.FaserfPermissionMatrix
import de.faserf.settingsui.FaserfSetupWizardShell
import de.faserf.settingsui.SetupWizardStepSpec
import de.faserf.updater.UpdatePreferencesStore
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Responsive 4-step Setup & Full Categorized Permission Matrix Wizard for Phone & Android TV:
 * 1. Welcome
 * 2. Live ~30-Permission Matrix (Core, Automation Pro, OEM & Android 17/18, Privileged)
 *    with expandable Why & How-To-Grant guides, Restricted Settings callout, ADB copy, and 1-Tap Auto-Grant
 * 3. Optional QR / HA SSO Pairing
 * 4. Restore Backup / Ready
 */
@Composable
fun SetupWizardDialog(
    configStore: EcosystemConfigStore,
    onOpenQrLogin: () -> Unit,
    onRestoreBackup: () -> Unit,
    onFinish: () -> Unit,
    onSkipSession: () -> Unit = onFinish,
    initialStep: SetupStep = SetupStep.WELCOME,
    onStepChanged: (SetupStep) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val isDe = remember { Locale.getDefault().language.equals("de", ignoreCase = true) }
    val isTv = remember(context) {
        BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride)
    }
    val prefs = remember(context) { UpdatePreferencesStore(context) }

    var stepName by rememberSaveable(initialStep) { mutableStateOf(initialStep.name) }
    val step = SetupStep.entries.firstOrNull { it.name == stepName } ?: SetupStep.WELCOME
    fun setStep(next: SetupStep) {
        stepName = next.name
        onStepChanged(next)
    }

    var snapshot by remember(isTv) { mutableStateOf(inspectLauncherPermissions(context, isTv)) }
    var autoGrantBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    val requestGrant = rememberLauncherPermissionRequester {
        snapshot = inspectLauncherPermissions(context, isTv)
    }

    fun finishSetup() {
        configStore.update { it.copy(setupCompleted = true) }
        prefs.recordInstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.BUILD_DATE)
        onFinish()
    }

    DisposableEffect(lifecycleOwner, context, isTv) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = inspectLauncherPermissions(context, isTv)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler {
        if (step != SetupStep.WELCOME) setStep(resolveBackSetupStep(step)) else onSkipSession()
    }

    val essentialGranted = snapshot.items.count { it.id.isEssential && it.granted }
    val essentialTotal = snapshot.items.count { it.id.isEssential }
    val allEssentialReady = essentialGranted >= essentialTotal

    val stepSpecs = remember(step, essentialGranted, essentialTotal, snapshot.grantedCount, snapshot.totalCount, isDe) {
        listOf(
            SetupWizardStepSpec(
                id = SetupStep.WELCOME.name,
                title = context.getString(R.string.setup_welcome_title),
                subtitle = context.getString(R.string.setup_welcome_body),
                iconKey = "home",
                completed = step.ordinal > SetupStep.WELCOME.ordinal,
            ),
            SetupWizardStepSpec(
                id = SetupStep.PERMISSIONS.name,
                title = context.getString(R.string.setup_perms_title),
                subtitle = if (isDe) {
                    "$essentialGranted/$essentialTotal wichtig · ${snapshot.grantedCount}/${snapshot.totalCount} gesamt · aktualisiert automatisch."
                } else {
                    "$essentialGranted/$essentialTotal essential · ${snapshot.grantedCount}/${snapshot.totalCount} total · auto-refreshes."
                },
                iconKey = "shield",
                completed = allEssentialReady && step.ordinal > SetupStep.PERMISSIONS.ordinal,
            ),
            SetupWizardStepSpec(
                id = SetupStep.PAIR_HUB.name,
                title = context.getString(R.string.setup_pair_title),
                subtitle = context.getString(R.string.setup_pair_body),
                iconKey = "qr",
                completed = configStore.current.hermesConfigured || step.ordinal > SetupStep.PAIR_HUB.ordinal,
            ),
            SetupWizardStepSpec(
                id = SetupStep.READY.name,
                title = context.getString(R.string.setup_ready_title),
                subtitle = context.getString(R.string.setup_ready_body),
                iconKey = "check",
                completed = false,
            ),
        )
    }

    val primaryLabel = when (step) {
        SetupStep.WELCOME -> stringResource(R.string.setup_continue)
        SetupStep.PERMISSIONS -> if (allEssentialReady) stringResource(R.string.setup_continue) else stringResource(R.string.setup_skip_for_now)
        SetupStep.PAIR_HUB -> stringResource(R.string.setup_open_qr)
        SetupStep.READY -> stringResource(R.string.setup_finish)
    }
    val skipLabel = when (step) {
        SetupStep.WELCOME -> stringResource(R.string.setup_skip_for_now)
        SetupStep.PERMISSIONS -> stringResource(R.string.setup_skip_for_now)
        SetupStep.PAIR_HUB -> stringResource(R.string.setup_skip)
        SetupStep.READY -> stringResource(R.string.setup_restore_backup)
    }

    FaserfSetupWizardShell(
        steps = stepSpecs,
        activeIndex = step.ordinal,
        primaryLabel = primaryLabel,
        onPrimary = {
            when (step) {
                SetupStep.WELCOME -> setStep(SetupStep.PERMISSIONS)
                SetupStep.PERMISSIONS -> setStep(resolveNextSetupStep(step))
                SetupStep.PAIR_HUB -> onOpenQrLogin()
                SetupStep.READY -> finishSetup()
            }
        },
        backLabel = if (step != SetupStep.WELCOME) stringResource(R.string.setup_back) else null,
        onBack = if (step != SetupStep.WELCOME) ({ setStep(resolveBackSetupStep(step)) }) else null,
        skipLabel = skipLabel,
        onSkip = when (step) {
            SetupStep.WELCOME -> onSkipSession
            SetupStep.PERMISSIONS -> onSkipSession
            SetupStep.PAIR_HUB -> ({ setStep(SetupStep.READY) })
            SetupStep.READY -> ({ onRestoreBackup(); finishSetup() })
        },
        isTv = isTv,
        scrollableBody = step != SetupStep.PERMISSIONS,
    ) { activeSpec ->
        when (SetupStep.entries.firstOrNull { it.name == activeSpec.id } ?: SetupStep.WELCOME) {
            SetupStep.WELCOME -> Text(
                if (isDe) "Pixel 10 Pro / Android 17–18 Design auf dem Handy, Google TV Streamer & TCL-Integration auf dem TV."
                else "Pixel 10 Pro / Android 17–18 design on Phone, Google TV Streamer & TCL integration on TV.",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
            SetupStep.PERMISSIONS -> FaserfPermissionMatrix(
                snapshot = snapshot,
                packageName = context.packageName,
                isTv = isTv,
                onGrant = requestGrant,
                onRefresh = { snapshot = inspectLauncherPermissions(context, isTv) },
                onAutoGrantAll = {
                    if (autoGrantBusy) return@FaserfPermissionMatrix
                    autoGrantBusy = true
                    scope.launch {
                        val res = AutomationRuntimeBridge.autoGrantAllPermissions(isFullFleet = BuildConfig.FULL_FLEET)
                        val ok = res.values.count { it }
                        statusMessage = context.getString(R.string.perm_wizard_grant_result_fmt, ok, res.size)
                        snapshot = inspectLauncherPermissions(context, isTv)
                        autoGrantBusy = false
                    }
                },
                autoGrantBusy = autoGrantBusy,
                statusMessage = statusMessage,
                accessibilityComponent = launcherAccessibilityComponent(context),
                notificationListenerComponent = launcherNotificationListenerComponent(context),
                modifier = Modifier.fillMaxSize(),
            )
            SetupStep.PAIR_HUB -> Text(
                if (isDe) "Scanne den QR-Code, um Home Assistant, Hermes, Medien & Updates über alle Geräte zu synchronisieren."
                else "Scan the QR code to sync Home Assistant, Hermes, Media & Updates across all devices.",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
            SetupStep.READY -> Text(
                if (isDe) "Alles bereit! Du kannst Setup, Rechte-Matrix, What's New & OTA-Updates jederzeit in den Einstellungen öffnen."
                else "You're all set! Re-open Setup, Permissions Matrix, What's New & OTA updates anytime in Settings.",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
        }
    }
}
