// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.shorts.ShortItem
import de.faserf.shortshub.R
import de.faserf.shortshub.ShortsHubController
import de.faserf.shortshub.ShortsHubUiState
import kotlinx.coroutines.launch

@Composable
fun ShortsDiscoverTab(
    controller: ShortsHubController,
    state: ShortsHubUiState,
    onPlayItem: (ShortItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember(state.searchQuery) { mutableStateOf(state.searchQuery) }
    val quickTopics = listOf("tech", "kotlin", "cooking", "science", "music", "fitness")

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        Text(stringResource(R.string.shorts_tab_discover), style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.shorts_search_hint)) },
            trailingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scope.launch { controller.search(query) } }) { Text("Search") }
            quickTopics.take(3).forEach { topic ->
                FilterChip(selected = false, onClick = { query = topic; scope.launch { controller.search(topic) } }, label = { Text("#$topic") })
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.discoverResults, key = { it.itemKey }) { item ->
                ShortListRow(item = item, onClick = { onPlayItem(item) })
            }
        }
    }
}

@Composable
fun ShortsLibraryTab(
    controller: ShortsHubController,
    state: ShortsHubUiState,
    onPlayItem: (ShortItem) -> Unit,
) {
    var mode by remember { mutableStateOf("saved") }
    val list = if (mode == "saved") state.savedItems else state.historyItems

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.shorts_tab_saved), style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
            if (mode == "history" && state.historyItems.isNotEmpty()) {
                TextButton(onClick = { controller.clearHistory() }) { Text(stringResource(R.string.shorts_clear_history)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == "saved", onClick = { mode = "saved" }, label = { Text("Saved (${state.savedItems.size})") })
            FilterChip(selected = mode == "history", onClick = { mode = "history" }, label = { Text("History (${state.historyItems.size})") })
        }
        Spacer(Modifier.height(12.dp))
        if (list.isEmpty()) {
            Text(
                stringResource(if (mode == "saved") R.string.shorts_saved_empty else R.string.shorts_history_empty),
                color = Color.White.copy(alpha = 0.65f),
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.itemKey }) { item ->
                    ShortListRow(item = item, onClick = { onPlayItem(item) })
                }
            }
        }
    }
}

@Composable
private fun ShortListRow(item: ShortItem, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Text(
            "${item.provider.displayName} · ${item.creatorName.ifBlank { "Creator" }}",
            color = Color(0xFFF43F5E),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(item.title.ifBlank { item.canonicalUrl }, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
    }
}
