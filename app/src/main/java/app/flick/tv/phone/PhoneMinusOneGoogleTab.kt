// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.hermesjarvis.HermesInsight

private const val GOOGLE_APP_PKG = "com.google.android.googlequicksearchbox"
private const val GOOGLE_NEWS_PKG = "com.google.android.apps.magazines"
private const val GOOGLE_LENS_PKG = "com.google.ar.lens"
private const val GOOGLE_GEMINI_PKG = "com.google.android.apps.bard"

internal fun LazyGridScope.googleMinusOneTabItems(
    context: Context,
    bentoCols: Int,
    headlines: List<HermesInsight>,
) {
    item(key = "google_search_pill", span = { GridItemSpan(bentoCols) }) {
        GoogleSearchPill(
            onSearch = { launchGoogleSearch(context) },
            onVoice = { launchGoogleVoiceSearch(context) },
            onLens = { launchGoogleLens(context) },
        )
    }
    item(key = "google_quick_actions", span = { GridItemSpan(bentoCols) }) {
        GoogleQuickActionsRow(context = context)
    }
    item(key = "google_discover_hero", span = { GridItemSpan(bentoCols) }) {
        GoogleDiscoverHeroCard(
            headlines = headlines,
            onOpenDiscover = { launchGoogleDiscover(context) },
        )
    }
}

@Composable
private fun GoogleSearchPill(
    onSearch: () -> Unit,
    onVoice: () -> Unit,
    onLens: () -> Unit,
) {
    Surface(
        onClick = onSearch,
        shape = LauncherShapeTokens.Pill,
        color = Color(0xC20F172A),
        border = BorderStroke(1.dp, Color(0x2EFFFFFF)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = FaserfDarkColors.Info,
                    modifier = Modifier.size(19.dp),
                )
            }
            Text(
                text = stringResource(R.string.phone_google_search_hint),
                color = Color(0xD9E2E8F0),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onVoice,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(0x1EFFFFFF)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = stringResource(R.string.phone_google_voice_search),
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onLens,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(0x1EFFFFFF)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CenterFocusWeak,
                    contentDescription = stringResource(R.string.phone_google_open_lens),
                    tint = FaserfDarkColors.Info,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun GoogleQuickActionsRow(context: Context) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GoogleQuickActionTile(
            label = stringResource(R.string.phone_google_action_discover),
            icon = Icons.Rounded.Explore,
            tint = FaserfDarkColors.Info,
            onClick = { launchGoogleDiscover(context) },
        )
        GoogleQuickActionTile(
            label = stringResource(R.string.phone_google_action_news),
            icon = Icons.Rounded.Newspaper,
            tint = Color(0xFF60A5FA),
            onClick = { launchPackageOrUrl(context, GOOGLE_NEWS_PKG, "https://news.google.com") },
        )
        GoogleQuickActionTile(
            label = stringResource(R.string.phone_google_action_weather),
            icon = Icons.Rounded.WbSunny,
            tint = FaserfDarkColors.Warn,
            onClick = { launchGoogleWeather(context) },
        )
        GoogleQuickActionTile(
            label = stringResource(R.string.phone_google_action_lens),
            icon = Icons.Rounded.CenterFocusWeak,
            tint = Color(0xFF34D399),
            onClick = { launchGoogleLens(context) },
        )
        GoogleQuickActionTile(
            label = stringResource(R.string.phone_google_action_gemini),
            icon = Icons.Rounded.AutoAwesome,
            tint = Color(0xFFA78BFA),
            onClick = { launchGoogleGemini(context) },
        )
    }
}

@Composable
private fun GoogleQuickActionTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = LauncherShapeTokens.Dialog,
        color = Color(0xBA0F172A),
        border = BorderStroke(1.dp, Color(0x24FFFFFF)),
        modifier = Modifier.width(92.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
            }
            Text(
                text = label,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GoogleDiscoverHeroCard(
    headlines: List<HermesInsight>,
    onOpenDiscover: () -> Unit,
) {
    Surface(
        onClick = onOpenDiscover,
        shape = LauncherShapeTokens.CardLarge,
        color = Color(0xC20F172A),
        border = BorderStroke(1.dp, Color(0x337DD3FC)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0x2E38BDF8), Color.Transparent),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0x3338BDF8)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Explore,
                        contentDescription = null,
                        tint = FaserfDarkColors.Info,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.phone_discover_title),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.phone_discover_subtitle),
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(LauncherShapeTokens.Pill)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(onClick = onOpenDiscover)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.phone_google_action_discover),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }

            if (headlines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.phone_google_headlines_title),
                        color = Color(0xB8E2E8F0),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    headlines.take(3).forEach { insight ->
                        Surface(
                            shape = LauncherShapeTokens.Dialog,
                            color = Color(0x801E293B),
                            border = BorderStroke(1.dp, Color(0x1CFFFFFF)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = insight.badge,
                                    color = FaserfDarkColors.Info,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = insight.title,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = insight.body,
                                    color = M3ExpressiveTokens.OnSurfaceMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun launchGoogleSearch(context: Context) {
    val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
        setPackage(GOOGLE_APP_PKG)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(searchIntent) }.isSuccess) return
    launchPackageOrUrl(context, GOOGLE_APP_PKG, "https://www.google.com")
}

private fun launchGoogleVoiceSearch(context: Context) {
    val voiceIntent = Intent(RecognizerIntent.ACTION_WEB_SEARCH).apply {
        setPackage(GOOGLE_APP_PKG)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(voiceIntent) }.isSuccess) return
    val genericVoice = Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(genericVoice) }.isSuccess) return
    launchGoogleSearch(context)
}

private fun launchGoogleLens(context: Context) {
    val lensDeepLink = Intent(Intent.ACTION_VIEW, Uri.parse("googleapp://lens")).apply {
        setPackage(GOOGLE_APP_PKG)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(lensDeepLink) }.isSuccess) return
    launchPackageOrUrl(context, GOOGLE_LENS_PKG, "https://lens.google.com")
}

private fun launchGoogleWeather(context: Context) {
    val weatherIntent = Intent(Intent.ACTION_VIEW, Uri.parse("dynact://velour/weather/ProxyActivity")).apply {
        setPackage(GOOGLE_APP_PKG)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(weatherIntent) }.isSuccess) return
    val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=weather"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(web) }
}

private fun launchGoogleGemini(context: Context) {
    val geminiLaunch = context.packageManager.getLaunchIntentForPackage(GOOGLE_GEMINI_PKG)
    if (geminiLaunch != null && runCatching { context.startActivity(geminiLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) {
        return
    }
    val assistant = Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(assistant) }.isSuccess) return
    val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(web) }
}

internal fun launchGoogleDiscover(context: Context) {
    launchPackageOrUrl(context, GOOGLE_APP_PKG, "https://discover.google.com")
}

private fun launchPackageOrUrl(context: Context, packageName: String, fallbackUrl: String) {
    val appIntent = context.packageManager.getLaunchIntentForPackage(packageName)
    val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl))
    runCatching {
        context.startActivity((appIntent ?: fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
