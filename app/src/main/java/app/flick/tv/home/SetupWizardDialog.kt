package app.flick.tv.home

import android.Manifest
import android.app.role.RoleManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Security
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.R
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.FaserfSetupWizardShell
import de.faserf.settingsui.SetupWizardStepSpec
import java.util.Locale
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Responsive 4-step Setup & Permissions Wizard for both Pixel Phone & Android TV:
 * 1. Welcome
 * 2. Live Permissions (Essential + Optional, auto-refreshes via ON_RESUME)
 * 3. Optional QR / HA SSO Pairing (keeps wizard state intact)
 * 4. Restore Backup / Ready
 */
@Composable
fun SetupWizardDialog(
    configStore: EcosystemConfigStore,
    onOpenQrLogin: () -> Unit,
    onRestoreBackup: () -> Unit,
    onFinish: () -> Unit,
    initialStep: SetupStep = SetupStep.WELCOME,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isDe = Locale.getDefault().language.equals("de", ignoreCase = true)

    var stepName by rememberSaveable { mutableStateOf(initialStep.name) }
    val step = SetupStep.entries.firstOrNull { it.name == stepName } ?: SetupStep.WELCOME
    fun setStep(next: SetupStep) { stepName = next.name }

    var permissions by remember { mutableStateOf(inspectSetupPermissions(context)) }
    val progress = remember(permissions) { computeSetupProgress(permissions) }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permissions = inspectSetupPermissions(context)
    }
    val runtimePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissions = inspectSetupPermissions(context)
    }

    // Automatically re-check all permissions the instant user returns from Android Settings.
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = inspectSetupPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Prevent accidental escape via system Back button during setup.
    BackHandler {
        if (step != SetupStep.WELCOME) {
            setStep(resolveBackSetupStep(step))
        }
    }

    val isTv = remember(context) {
        app.flick.tv.BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride)
    }
    val stepSpecs = remember(step, progress, isDe) {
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
                    "${progress.essentialGranted}/${progress.essentialTotal} wichtig · aktualisiert sich automatisch."
                } else {
                    "${progress.essentialGranted}/${progress.essentialTotal} essential ready · refreshes automatically."
                },
                iconKey = "shield",
                completed = progress.allEssentialGranted && step.ordinal > SetupStep.PERMISSIONS.ordinal,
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
        SetupStep.PERMISSIONS -> if (progress.allEssentialGranted) stringResource(R.string.setup_continue) else stringResource(R.string.setup_skip_for_now)
        SetupStep.PAIR_HUB -> stringResource(R.string.setup_open_qr)
        SetupStep.READY -> stringResource(R.string.setup_finish)
    }
    val skipLabel = when (step) {
        SetupStep.WELCOME -> stringResource(R.string.setup_skip)
        SetupStep.PAIR_HUB -> stringResource(R.string.setup_skip)
        SetupStep.READY -> stringResource(R.string.setup_restore_backup)
        SetupStep.PERMISSIONS -> null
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
                SetupStep.READY -> {
                    configStore.update { it.copy(setupCompleted = true) }
                    onFinish()
                }
            }
        },
        backLabel = if (step != SetupStep.WELCOME) stringResource(R.string.setup_back) else null,
        onBack = if (step != SetupStep.WELCOME) ({ setStep(resolveBackSetupStep(step)) }) else null,
        skipLabel = skipLabel,
        onSkip = when (step) {
            SetupStep.WELCOME -> ({ configStore.update { it.copy(setupCompleted = true) }; onFinish() })
            SetupStep.PAIR_HUB -> ({ setStep(SetupStep.READY) })
            SetupStep.READY -> ({ onRestoreBackup(); configStore.update { it.copy(setupCompleted = true) }; onFinish() })
            SetupStep.PERMISSIONS -> null
        },
        isTv = isTv,
    ) { activeSpec ->
        when (SetupStep.entries.firstOrNull { it.name == activeSpec.id } ?: SetupStep.WELCOME) {
            SetupStep.WELCOME -> Text(
                if (isDe) "Pixel 11 Pro / Android 18 Design auf dem Handy, Google TV Streamer Oberfläche auf dem TV."
                else "Pixel 11 Pro / Android 18 design on Phone, Google TV Streamer experience on TV.",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
            SetupStep.PERMISSIONS -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val essential = permissions.filter { it.isEssential }
                val optional = permissions.filterNot { it.isEssential }
                SectionLabel(if (isDe) "Wichtig" else "Essential")
                essential.forEach { item ->
                    PermissionRow(item, isDe) {
                        val roleIntent = if (item.id == SetupPermissionId.DEFAULT_HOME) {
                            buildRoleRequestIntent(context, RoleManager.ROLE_HOME)
                        } else null
                        if (roleIntent != null) {
                            runCatching { roleLauncher.launch(roleIntent) }
                                .onFailure { runCatching { context.startActivity(buildSetupPermissionIntent(context, item.id)) } }
                        } else {
                            runCatching { context.startActivity(buildSetupPermissionIntent(context, item.id)) }
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                SectionLabel(if (isDe) "OEM & Gesundheit" else "OEM & Health Hub")
                optional.forEach { item ->
                    PermissionRow(item, isDe) {
                        when (item.id) {
                            SetupPermissionId.DEFAULT_ASSISTANT -> {
                                val roleIntent = buildRoleRequestIntent(context, RoleManager.ROLE_ASSISTANT)
                                if (roleIntent != null) {
                                    runCatching { roleLauncher.launch(roleIntent) }
                                        .onFailure { runCatching { context.startActivity(buildSetupPermissionIntent(context, item.id)) } }
                                } else {
                                    runCatching { context.startActivity(buildSetupPermissionIntent(context, item.id)) }
                                }
                            }
                            SetupPermissionId.CALENDAR -> runtimePermLauncher.launch(Manifest.permission.READ_CALENDAR)
                            SetupPermissionId.CONTACTS -> runtimePermLauncher.launch(Manifest.permission.READ_CONTACTS)
                            else -> runCatching { context.startActivity(buildSetupPermissionIntent(context, item.id)) }
                        }
                    }
                }
            }
            SetupStep.PAIR_HUB -> Text(
                if (isDe) "Scanne den QR-Code, um Home Assistant, Hermes, Medien & Updates über alle Geräte zu synchronisieren."
                else "Scan the QR code to sync Home Assistant, Hermes, Media & Updates across all devices.",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
            SetupStep.READY -> Text(
                if (isDe) "Alles bereit! Du kannst später jederzeit in den Einstellungen Backups einspielen oder OTA-Updates prüfen."
                else "You're all set! Restore backups or check OTA updates anytime inside Settings.",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 13.5.sp,
            )
        }
    }
}

@Composable
private fun WizardHeader(icon: ImageVector, accent: Color, title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(48.dp).background(accent.copy(alpha = 0.22f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(25.dp))
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(body, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 13.5.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun PermissionRow(item: SetupPermissionItem, isDe: Boolean, onGrant: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x521E293B))
            .border(1.dp, if (item.granted) Color(0x4434D399) else M3ExpressiveTokens.GlassHairline, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (isDe) item.titleDe else item.titleEn, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Text(if (isDe) item.reasonDe else item.reasonEn, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
        if (item.granted) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .background(Color(0x3334D399), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Icon(Icons.Default.CheckCircle, null, tint = FaserfDarkColors.Ok, modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.setup_granted), color = Color(0xFF6EE7B7), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Surface(
                onClick = onGrant,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = M3ExpressiveTokens.AccentPrimary,
                    contentColor = M3ExpressiveTokens.SurfaceBase,
                    focusedContainerColor = Color.White,
                ),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                ),
            ) {
                Text(
                    stringResource(R.string.setup_grant),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun PrimaryPill(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3ExpressiveTokens.AccentPrimary,
            contentColor = M3ExpressiveTokens.SurfaceBase,
            focusedContainerColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
    ) {
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
    }
}

@Composable
private fun SecondaryPill(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x551E293B),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(999.dp)),
        ),
    ) {
        Text(label, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp))
    }
}
