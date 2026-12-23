package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import coil.compose.AsyncImage
import de.faserf.common.M3ExpressiveTokens
import kotlinx.coroutines.launch

/**
 * Pixel Launcher 17 All Apps Drawer (`all_apps_content.xml` + `all_apps_fast_scroller.xml`):
 * - Rounded Material You search bar
 * - Suggested apps row (smartly prioritized, not alphabetical)
 * - Right-edge alphabet fast-scroller thumb with floating letter indicator
 * - Long-press support for every app icon
 */
@Composable
fun PixelPhoneDrawer(
    apps: List<AppEntry>,
    suggestedApps: List<AppEntry>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onLaunch: (AppEntry) -> Unit,
    onSmartAction: () -> Unit = {},
    onLongPress: (AppEntry) -> Unit,
    onClose: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val filtered = remember(apps, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) apps
        else apps.filter { it.name.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
    }
    val letters = remember(filtered) {
        filtered.map { it.name.firstOrNull()?.uppercaseChar() ?: '#' }
            .distinct()
            .sorted()
    }
    val firstIndexByLetter = remember(filtered) {
        val map = LinkedHashMap<Char, Int>()
        filtered.forEachIndexed { idx, app ->
            val ch = app.name.firstOrNull()?.uppercaseChar() ?: '#'
            map.putIfAbsent(ch, idx)
        }
        map
    }
    var activeLetter by remember { mutableStateOf<Char?>(null) }
    var scrollerHeightPx by remember { mutableStateOf(1) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xF2101622), Color(0xFA090D16))))
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 18.dp, end = 24.dp, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Search Pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                    .background(Color(0xAA1E293B))
                    .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Search, null, tint = Color(0xFFCBD5E1), modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) Text(stringResource(R.string.ui_search_apps_home), color = Color(0xFF94A3B8), fontSize = 15.sp)
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        Icons.Default.Close,
                        "Clear",
                        tint = Color(0xFFCBD5E1),
                        modifier = Modifier.size(20.dp).clickable { onSearchChange("") },
                    )
                } else {
                    Icon(
                        Icons.Default.Close,
                        "Close",
                        tint = Color(0xFFCBD5E1),
                        modifier = Modifier.size(20.dp).clickable(onClick = onClose),
                    )
                }
            }

            val isSmartQuery = remember(searchQuery) {
                val lower = searchQuery.trim().lowercase()
                lower.length >= 2 && listOf("licht", "light", "ambilight", "tv", "screensaver", "wetter", "weather", "hermes").any { lower.contains(it) }
            }
            if (isSmartQuery) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusLg))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), RoundedCornerShape(M3ExpressiveTokens.RadiusLg))
                        .clickable(onClick = onSmartAction)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("Ask Hermes: \"$searchQuery\"", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Suggested Apps Row (only when not filtering)
            if (searchQuery.isBlank() && suggestedApps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Suggested",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusXl))
                            .background(Color(0x441E293B))
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        suggestedApps.forEach { entry ->
                            PixelAdaptiveIcon(
                                entry = entry,
                                showLabel = true,
                                onClick = { onLaunch(entry) },
                                onLongClick = { onLongPress(entry) },
                            )
                        }
                    }
                }
            }

            // All Apps Grid
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(filtered, key = { "drawer_${it.packageName}" }) { entry ->
                    PixelAdaptiveIcon(
                        entry = entry,
                        showLabel = true,
                        onClick = { onLaunch(entry) },
                        onLongClick = { onLongPress(entry) },
                    )
                }
            }
        }

        // Right-edge Alphabet Fast-Scroller
        if (searchQuery.isBlank() && letters.size > 3) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = 136.dp, bottom = 36.dp, end = 3.dp)
                    .width(20.dp)
                    .fillMaxHeight()
                    .onSizeChanged { scrollerHeightPx = it.height.coerceAtLeast(1) }
                    .pointerInput(letters, firstIndexByLetter) {
                        detectVerticalDragGestures(
                            onDragEnd = { activeLetter = null },
                            onDragCancel = { activeLetter = null },
                            onVerticalDrag = { change, _ ->
                                val frac = (change.position.y / scrollerHeightPx).coerceIn(0f, 0.999f)
                                val idx = (frac * letters.size).toInt().coerceIn(0, letters.lastIndex)
                                val letter = letters[idx]
                                if (letter != activeLetter) {
                                    activeLetter = letter
                                    val target = firstIndexByLetter[letter] ?: return@detectVerticalDragGestures
                                    scope.launch { gridState.scrollToItem(target) }
                                }
                            },
                        )
                    },
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                letters.forEach { ch ->
                    val selected = ch == activeLetter
                    Text(
                        ch.toString(),
                        color = if (selected) MaterialTheme.colorScheme.primary else Color(0x99CBD5E1),
                        fontSize = if (selected) 11.sp else 9.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }

        // Floating Fast-Scroll Letter Bubble
        activeLetter?.let { ch ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.94f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    ch.toString(),
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * Clean borderless Pixel-style adaptive icon with optional label & long-press menu hook.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixelAdaptiveIcon(
    entry: AppEntry,
    showLabel: Boolean = true,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .width(74.dp)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.28f), spotColor = Color.Black.copy(alpha = 0.35f))
                .clip(CircleShape)
                .background(if (entry.artwork != null) Color.Transparent else Color(0xFF1E293B)),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.artwork != null) {
                AsyncImage(
                    model = entry.artwork,
                    contentDescription = entry.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    entry.name.take(1).uppercase(),
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (showLabel) {
            Text(
                entry.name,
                color = Color.White,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
