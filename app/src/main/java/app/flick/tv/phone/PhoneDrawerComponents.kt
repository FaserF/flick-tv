// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shortcut
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material.icons.rounded.WorkOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.homeassistant.HaControl
import de.faserf.plugin.PluginSearchHit
import kotlin.math.roundToInt

/** Monet-tinted Pixel Launcher search pill with focus ring and clear/close trailing action. */
@Composable
internal fun PhoneDrawerSearchPill(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val ringColor by animateColorAsState(
        targetValue = if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
        animationSpec = tween(durationMillis = 160),
        label = "searchFocusRing",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f))
            .border(1.dp, ringColor, RoundedCornerShape(999.dp))
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.phone_search_hint),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(
                    if (query.isNotEmpty()) MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
                    else Color.Transparent,
                )
                .clickable { if (query.isNotEmpty()) onQueryChange("") else onClose() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(if (query.isNotEmpty()) R.string.phone_search_clear else R.string.phone_search_close),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Sliding Personal / Work segment bar synced 1:1 with [HorizontalPager] swipe offset. */
@Composable
internal fun PhoneDrawerProfileSegmentBar(
    pagerState: PagerState,
    personalLabel: String,
    workLabel: String,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fraction = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f)
    val workDominant = fraction >= 0.5f

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f))
            .padding(3.dp),
    ) {
        val tabWidth = maxWidth / 2f
        val tabWidthPx = constraints.maxWidth / 2f
        Box(
            modifier = Modifier
                .offset { IntOffset(x = (fraction * tabWidthPx).roundToInt(), y = 0) }
                .width(tabWidth)
                .height(32.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            SegmentTabLabel(
                label = personalLabel,
                selected = !workDominant,
                modifier = Modifier.weight(1f).height(32.dp),
                onClick = { onSelectPage(0) },
            )
            SegmentTabLabel(
                label = workLabel,
                selected = workDominant,
                modifier = Modifier.weight(1f).height(32.dp),
                onClick = { onSelectPage(1) },
            )
        }
    }
}

@Composable
private fun SegmentTabLabel(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 150),
        label = "segmentTextColor",
    )
    Box(
        modifier = modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** Ultra-compact, low-prominence horizontal category micro-chips. */
@Composable
internal fun PhoneDrawerCategoryStrip(
    categories: List<PhoneAppCategory>,
    selectedCategory: PhoneAppCategory,
    onSelect: (PhoneAppCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        categories.forEach { cat ->
            val active = cat == selectedCategory
            val bg = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.42f)
            val fg = if (active) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f)
            Box(
                modifier = Modifier
                    .height(26.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(bg)
                    .clickable {
                        PhoneHaptics.tick(view)
                        onSelect(cat)
                    }
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(cat.labelRes),
                    color = fg,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Subtle Pixel-style Work profile pause/resume quiet mode banner. */
@Composable
internal fun PhoneDrawerWorkPauseBanner(
    isPaused: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f))
            .clickable(onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (isPaused) Icons.Rounded.Work else Icons.Rounded.WorkOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = stringResource(if (isPaused) R.string.phone_work_resume else R.string.phone_work_pause),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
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
) {
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current

    searchResults.mathResult?.let { res ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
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
    searchResults.haControls.forEach { ctrl ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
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
    contactMatches.forEach { contact ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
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
    shortcutMatches.forEach { sc ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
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
    if (pluginHits.isNotEmpty()) {
        PhonePluginSearchHitsList(pluginHits) { hit ->
            onHideKeyboard()
            onOpenPluginHit?.invoke(hit)
        }
    }
}

/** Toggles Private Space lock/unlock via device credential prompt or immediate fallback. */
internal fun handleTogglePrivateVault(
    context: android.content.Context,
    privateProfile: AndroidUserProfileInfo?,
    privateUnlocked: Boolean,
    launchConfirm: (android.content.Intent) -> Unit,
    onSetUnlocked: (Boolean) -> Unit,
) {
    if (privateUnlocked) {
        onSetUnlocked(false)
        privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, true) }
        return
    }
    val km = context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
    @Suppress("DEPRECATION")
    val confirmIntent = km?.createConfirmDeviceCredentialIntent(
        context.getString(R.string.phone_private_space_title),
        context.getString(R.string.phone_private_space_locked),
    )
    if (confirmIntent != null) {
        runCatching { launchConfirm(confirmIntent) }
    } else {
        onSetUnlocked(true)
        privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, false) }
    }
}
