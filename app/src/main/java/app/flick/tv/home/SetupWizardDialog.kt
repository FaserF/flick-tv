package app.flick.tv.home

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.R
import de.faserf.common.EcosystemConfigStore
import java.util.Locale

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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xF50B1628), Color(0xFC020617))))
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 700.dp)
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xCC0F172A))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(26.dp))
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Step progress indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    SetupStep.entries.forEachIndexed { idx, s ->
                        Box(
                            Modifier
                                .size(width = if (s == step) 28.dp else 8.dp, height = 8.dp)
                                .background(
                                    if (idx <= step.ordinal) Color(0xFF38BDF8) else Color(0x38FFFFFF),
                                    CircleShape,
                                ),
                        )
                    }
                }
                Text(
                    "${step.ordinal + 1} / ${SetupStep.entries.size}",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(110)) },
                label = "WizardStep",
            ) { current ->
                when (current) {
                    SetupStep.WELCOME -> WizardHeader(
                        icon = Icons.Default.Home,
                        accent = Color(0xFF38BDF8),
                        title = stringResource(R.string.setup_welcome_title),
                        body = stringResource(R.string.setup_welcome_body),
                    )
                    SetupStep.PERMISSIONS -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        WizardHeader(
                            icon = Icons.Default.Security,
                            accent = if (progress.allEssentialGranted) Color(0xFF34D399) else Color(0xFFFBBF24),
                            title = stringResource(R.string.setup_perms_title),
                            body = if (isDe) {
                                "${progress.essentialGranted}/${progress.essentialTotal} wichtig · aktualisiert sich automatisch nach dem Zurückkehren."
                            } else {
                                "${progress.essentialGranted}/${progress.essentialTotal} essential ready · refreshes automatically when you return."
                            },
                        )
                        val essential = permissions.filter { it.isEssential }
                        val optional = permissions.filterNot { it.isEssential }
                        SectionLabel(if (isDe) "Wichtig" else "Essential")
                        essential.forEach { item ->
                            PermissionRow(item, isDe) {
                                runCatching { context.startActivity(buildSetupPermissionIntent(context, item.id)) }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        SectionLabel(if (isDe) "Empfohlen" else "Recommended")
                        optional.forEach { item ->
                            PermissionRow(item, isDe) {
                                runCatching { context.startActivity(buildSetupPermissionIntent(context, item.id)) }
                            }
                        }
                    }
                    SetupStep.PAIR_HUB -> WizardHeader(
                        icon = Icons.Default.QrCode2,
                        accent = Color(0xFF818CF8),
                        title = stringResource(R.string.setup_pair_title),
                        body = stringResource(R.string.setup_pair_body),
                    )
                    SetupStep.READY -> WizardHeader(
                        icon = Icons.Default.CloudDownload,
                        accent = Color(0xFF34D399),
                        title = stringResource(R.string.setup_ready_title),
                        body = stringResource(R.string.setup_ready_body),
                    )
                }
            }

            // Action Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step != SetupStep.WELCOME) {
                    SecondaryPill(stringResource(R.string.setup_back)) {
                        setStep(resolveBackSetupStep(step))
                    }
                }
                when (step) {
                    SetupStep.WELCOME -> {
                        SecondaryPill(stringResource(R.string.setup_skip)) {
                            configStore.update { it.copy(setupCompleted = true) }
                            onFinish()
                        }
                        PrimaryPill(stringResource(R.string.setup_continue)) {
                            setStep(SetupStep.PERMISSIONS)
                        }
                    }
                    SetupStep.PERMISSIONS -> {
                        PrimaryPill(
                            if (progress.allEssentialGranted) stringResource(R.string.setup_continue)
                            else stringResource(R.string.setup_skip_for_now),
                        ) {
                            setStep(resolveNextSetupStep(step))
                        }
                    }
                    SetupStep.PAIR_HUB -> {
                        SecondaryPill(stringResource(R.string.setup_skip)) {
                            setStep(SetupStep.READY)
                        }
                        PrimaryPill(stringResource(R.string.setup_open_qr)) {
                            onOpenQrLogin()
                        }
                    }
                    SetupStep.READY -> {
                        SecondaryPill(stringResource(R.string.setup_restore_backup)) {
                            onRestoreBackup()
                            configStore.update { it.copy(setupCompleted = true) }
                            onFinish()
                        }
                        PrimaryPill(stringResource(R.string.setup_finish)) {
                            configStore.update { it.copy(setupCompleted = true) }
                            onFinish()
                        }
                    }
                }
            }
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
        Text(body, color = Color(0xFFCBD5E1), fontSize = 13.5.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), color = Color(0xFF94A3B8), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun PermissionRow(item: SetupPermissionItem, isDe: Boolean, onGrant: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x521E293B))
            .border(1.dp, if (item.granted) Color(0x4434D399) else Color(0x28FFFFFF), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (isDe) item.titleDe else item.titleEn, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Text(if (isDe) item.reasonDe else item.reasonEn, color = Color(0xFF94A3B8), fontSize = 11.5.sp, lineHeight = 15.sp)
        }
        if (item.granted) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .background(Color(0x3334D399), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF34D399), modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.setup_granted), color = Color(0xFF6EE7B7), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Surface(
                onClick = onGrant,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color(0xFF38BDF8),
                    contentColor = Color(0xFF020617),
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
            containerColor = Color(0xFF38BDF8),
            contentColor = Color(0xFF020617),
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
            focusedContentColor = Color(0xFF020617),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x28FFFFFF)), shape = RoundedCornerShape(999.dp)),
        ),
    ) {
        Text(label, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp))
    }
}
