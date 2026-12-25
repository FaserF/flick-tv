// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material.icons.rounded.WorkOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.designsystem.motion.FaserfMotion
import kotlin.math.roundToInt

/** Monet-tinted Pixel Launcher search pill with focus lift/ring, live search indicator, and clear/close morph. */
@Composable
internal fun PhoneDrawerSearchPill(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    isLiveSearching: Boolean = false,
    reducedMotion: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val ringColor by animateColorAsState(
        targetValue = if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
        animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
        label = "searchFocusRing",
    )
    val pillScale by animateFloatAsState(
        targetValue = if (focused && !reducedMotion) 1.015f else 1f,
        animationSpec = if (reducedMotion) snap() else FaserfMotion.spatialSnappy(),
        label = "searchFocusScale",
    )
    val iconTint by animateColorAsState(
        targetValue = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
        label = "searchIconTint",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .graphicsLayer {
                scaleX = pillScale
                scaleY = pillScale
            }
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f))
            .border(1.dp, ringColor, RoundedCornerShape(999.dp))
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AnimatedContent(
            targetState = isLiveSearching,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(snap()) togetherWith fadeOut(snap())
                } else {
                    (fadeIn(FaserfMotion.fastTween()) + scaleIn(FaserfMotion.spatialSnappy(), initialScale = 0.75f)) togetherWith
                        (fadeOut(FaserfMotion.fastTween()) + scaleOut(FaserfMotion.fastTween(), targetScale = 0.75f))
                }
            },
            label = "searchLeadingIconMorph",
        ) { loading ->
            if (loading) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            androidx.compose.animation.AnimatedVisibility(
                visible = query.isEmpty(),
                enter = if (reducedMotion) fadeIn(snap()) else fadeIn(FaserfMotion.fastTween()),
                exit = if (reducedMotion) fadeOut(snap()) else fadeOut(FaserfMotion.fastTween()),
            ) {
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
                    .onFocusChanged { focused = it.isFocused }
                    .testTag("drawer/search_input"),
            )
        }
        val clearBg by animateColorAsState(
            targetValue = if (query.isNotEmpty()) MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.78f)
            else Color.Transparent,
            animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
            label = "searchTrailingBg",
        )
        Box(
            modifier = Modifier
                .size(34.dp)
                .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.90f)
                .clip(CircleShape)
                .background(clearBg)
                .clickable { if (query.isNotEmpty()) onQueryChange("") else onClose() }
                .testTag("drawer/search_clear"),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = query.isNotEmpty(),
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        (scaleIn(FaserfMotion.spatialSnappy(), initialScale = 0.7f) + fadeIn(FaserfMotion.fastTween())) togetherWith
                            (scaleOut(FaserfMotion.fastTween(), targetScale = 0.7f) + fadeOut(FaserfMotion.fastTween()))
                    }
                },
                label = "searchTrailingIconMorph",
            ) { hasQuery ->
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(if (hasQuery) R.string.phone_search_clear else R.string.phone_search_close),
                    tint = if (hasQuery) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = if (hasQuery) 0f else 90f },
                )
            }
        }
    }
}

/** Whisper-subtle, ultra-compact Personal / Work indicator synced 1:1 with [HorizontalPager] swipe offset. */
@Composable
internal fun PhoneDrawerProfileSegmentBar(
    pagerState: PagerState,
    personalLabel: String,
    workLabel: String,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val fraction = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f)
    val workDominant = fraction >= 0.5f

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .width(132.dp)
                .height(18.dp),
        ) {
            val tabWidthPx = constraints.maxWidth / 2f
            val indicatorWidth = 20.dp
            val centerOffsetPx = (tabWidthPx - with(androidx.compose.ui.platform.LocalDensity.current) { indicatorWidth.toPx() }) / 2f
            Row(modifier = Modifier.fillMaxWidth().height(15.dp)) {
                SegmentTabLabel(
                    label = personalLabel,
                    selected = !workDominant,
                    modifier = Modifier.weight(1f).height(15.dp),
                    onClick = { PhoneHaptics.tick(view); onSelectPage(0) },
                )
                SegmentTabLabel(
                    label = workLabel,
                    selected = workDominant,
                    modifier = Modifier.weight(1f).height(15.dp),
                    onClick = { PhoneHaptics.tick(view); onSelectPage(1) },
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset { IntOffset(x = (fraction * tabWidthPx + centerOffsetPx).roundToInt(), y = 0) }
                    .width(indicatorWidth)
                    .height(2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.68f)),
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
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f)
        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
        animationSpec = tween(durationMillis = 140),
        label = "segmentTextColor",
    )
    Box(
        modifier = modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
    reducedMotion: Boolean = false,
) {
    val view = LocalView.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = if (reducedMotion) snap() else FaserfMotion.spatialSnappy())
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        categories.forEach { cat ->
            val active = cat == selectedCategory
            val bg by animateColorAsState(
                targetValue = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.42f),
                animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
                label = "catChipBg",
            )
            val fg by animateColorAsState(
                targetValue = if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
                animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
                label = "catChipFg",
            )
            Box(
                modifier = Modifier
                    .height(26.dp)
                    .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.94f)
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
    reducedMotion: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .pressScaleBounce(reducedMotion = reducedMotion)
            .clip(RoundedCornerShape(24.dp))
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
