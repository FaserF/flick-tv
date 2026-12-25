// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shortcut
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.homeassistant.HaControl
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.plugin.PluginSearchHit

@Composable
internal fun ProfileSegment(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
        label = "profileSegmentBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else M3ExpressiveTokens.OnSurfaceMuted,
        animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
        label = "profileSegmentFg",
    )
    Box(
        modifier = modifier
            .pressScaleBounce(reducedMotion = reducedMotion)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .clickable {
                PhoneHaptics.tick(view)
                onClick()
            }
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun PrivateSpaceHeaderCard(
    unlocked: Boolean,
    reducedMotion: Boolean = false,
    onToggle: () -> Unit,
) {
    val view = LocalView.current
    val borderColor by animateColorAsState(
        targetValue = if (unlocked) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else Color(0x2EFFFFFF),
        animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
        label = "privateSpaceBorder",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .pressScaleBounce(reducedMotion = reducedMotion)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x521E293B))
            .border(1.dp, borderColor, RoundedCornerShape(20.dp))
            .clickable {
                PhoneHaptics.tick(view)
                onToggle()
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (unlocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.phone_private_space_title), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(if (unlocked) R.string.phone_private_space_unlocked else R.string.phone_private_space_locked),
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 11.5.sp,
            )
        }
    }
}

@Composable
internal fun SearchDispatchPill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    Row(
        modifier = modifier
            .pressScaleBounce(reducedMotion = reducedMotion)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x441E293B))
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(16.dp))
            .clickable {
                PhoneHaptics.tick(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(label, color = Color.White, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Inline math, Home Assistant toggles, contacts, shortcuts, and plugin search rows. */
@Composable
internal fun PhoneDrawerSearchExtras(
    searchResults: PhoneSearchResults,
    contactMatches: List<PhoneContactMatch>,
    shortcutMatches: List<PhoneShortcutMatch>,
    pluginHits: List<PluginSearchHit>,
    onToggleHaControl: (HaControl) -> Unit,
    onHideKeyboard: () -> Unit,
    onOpenPluginHit: ((PluginSearchHit) -> Unit)?,
    reducedMotion: Boolean = false,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val enterAnim = if (reducedMotion) fadeIn(snap()) else expandVertically(FaserfMotion.spatialSnappy()) + fadeIn(FaserfMotion.fastTween())
    val exitAnim = if (reducedMotion) fadeOut(snap()) else shrinkVertically(FaserfMotion.fastTween()) + fadeOut(FaserfMotion.fastTween())

    AnimatedVisibility(visible = searchResults.mathResult != null, enter = enterAnim, exit = exitAnim) {
        searchResults.mathResult?.let { res ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScaleBounce(reducedMotion = reducedMotion)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f))
                    .clickable {
                        clipboard.setText(AnnotatedString(res))
                        PhoneHaptics.confirm(view)
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Calculate, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text("= $res", color = MaterialTheme.colorScheme.onSecondaryContainer, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.phone_search_tap_copy), color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f), fontSize = 11.sp)
            }
        }
    }
    AnimatedVisibility(visible = searchResults.haControls.isNotEmpty(), enter = enterAnim, exit = exitAnim) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            searchResults.haControls.forEach { ctrl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleBounce(reducedMotion = reducedMotion)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.68f))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Lightbulb, null, tint = if (ctrl.state == "on") Color(0xFFFDE047) else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Text(ctrl.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Switch(checked = ctrl.state == "on", onCheckedChange = { onToggleHaControl(ctrl) })
                }
            }
        }
    }
    AnimatedVisibility(visible = contactMatches.isNotEmpty(), enter = enterAnim, exit = exitAnim) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            contactMatches.forEach { contact ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleBounce(reducedMotion = reducedMotion)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f))
                        .clickable {
                            onHideKeyboard()
                            LocalCalendarAndContactsProvider.openContact(context, contact)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(contact.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    AnimatedVisibility(visible = shortcutMatches.isNotEmpty(), enter = enterAnim, exit = exitAnim) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            shortcutMatches.forEach { sc ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleBounce(reducedMotion = reducedMotion)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f))
                        .clickable {
                            onHideKeyboard()
                            PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Shortcut, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
                    Text(sc.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    AnimatedVisibility(visible = pluginHits.isNotEmpty(), enter = enterAnim, exit = exitAnim) {
        PhonePluginSearchHitsList(pluginHits) { hit ->
            onHideKeyboard()
            onOpenPluginHit?.invoke(hit)
        }
    }
}
