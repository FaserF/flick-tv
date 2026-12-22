package de.faserf.hermesjarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore

/**
 * Native Compose TV Hermes Agent section replacing standalone Jarvis TV UI.
 */
@Composable
fun HermesAgentScreen(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val cfg = configStore.current
    val vitals = remember { HermesSystemInspector.getVitals(context) }
    val downloads = remember { HermesSystemInspector.listDownloads() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF020617))
            .padding(40.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Hermes Agent & TV Inspector", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0F172A), RoundedCornerShape(16.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Device: ${vitals.optString("manufacturer")} ${vitals.optString("model")} (Android ${vitals.optString("android_version")})", color = Color(0xFFE2E8F0))
            Text("RAM used: ${vitals.optLong("ram_used_pct")}% / ${vitals.optLong("ram_total_mb")} MB", color = Color(0xFF94A3B8))
            Text("Storage free: ${vitals.optDouble("storage_free_gb")} GB / ${vitals.optDouble("storage_total_gb")} GB", color = Color(0xFF94A3B8))
            Text("Hermes endpoint: ${if (cfg.hermesConfigured) cfg.hermesUrl else "Not configured (auto-discovery active)"}", color = Color(0xFF38BDF8))
            Text("Downloads found: ${downloads.length()} files", color = Color(0xFF94A3B8))
            Text("Screensaver mode: ${if (cfg.useHaWebViewDream) "HA WebView Kiosk (30s ambient fallback)" else "Native Ambient"}", color = Color(0xFF94A3B8))
        }
        Button(onClick = onOpenSettings) { Text("Configure Hermes & Screensaver") }
        Button(onClick = onBack) { Text("Back to Home") }
    }
}
