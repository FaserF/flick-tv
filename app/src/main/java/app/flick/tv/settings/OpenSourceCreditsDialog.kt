// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import de.faserf.common.M3ExpressiveTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-screen Open-Source Credits dialog rendering bundled GPL-3.0 & third-party license notices.
 */
@Composable
fun OpenSourceCreditsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val noticesText by produceState(initialValue = "Loading license notices…", context) {
        value = withContext(Dispatchers.IO) {
            val candidates = listOf("licenses/THIRD_PARTY_NOTICES.md", "licenses/gpl/GPL-3.0.txt")
            val sections = buildList {
                for (path in candidates) {
                    runCatching {
                        context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    }.getOrNull()?.takeIf { it.isNotBlank() }?.let { add("=== $path ===\n$it") }
                }
                val listed = runCatching { context.assets.list("licenses")?.sorted().orEmpty() }.getOrDefault(emptyList())
                if (listed.isNotEmpty()) {
                    add("=== Bundled License Folders ===\n" + listed.joinToString("\n") { "- assets/licenses/$it" })
                }
            }
            if (sections.isEmpty()) {
                "Smart Home Launcher — GPL-3.0-only.\nFull notices: ${ProjectLinks.LICENCES}"
            } else {
                sections.joinToString("\n\n")
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xE6020617))
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(20.dp))
                    .background(M3ExpressiveTokens.SurfaceContainer),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Open-Source Credits (GPL-3.0-only)",
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Button(onClick = onDismiss) {
                            Text(stringResource(R.string.ui_close))
                        }
                    }
                    Text(
                        text = noticesText,
                        color = M3ExpressiveTokens.OnSurfaceMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
}
