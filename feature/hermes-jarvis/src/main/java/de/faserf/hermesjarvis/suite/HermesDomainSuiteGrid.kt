package de.faserf.hermesjarvis.suite

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.ecosystem.hermes.HermesMiniAppId

@Composable
internal fun HermesDomainSuiteGrid(
    pendingOutbox: Int,
    onOpenMiniApp: (HermesMiniAppId) -> Unit,
) {
    val suiteApps = HermesMiniAppId.entries.filter { it.group == "suite" }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        if (pendingOutbox > 0) {
            Text(
                "$pendingOutbox offline command(s) queued for automatic sync",
                color = Color(0xFFFBBF24),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(180.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(suiteApps, key = { it.name }) { app ->
                Surface(
                    onClick = { onOpenMiniApp(app) },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x88141822),
                        contentColor = Color.White,
                        focusedContainerColor = FaserfTvTokens.FocusFill,
                        focusedContentColor = FaserfTvTokens.FocusInverseText,
                    ),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(app.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("Hermes Domain Module", fontSize = 11.sp, color = Color(0xAA94A3B8))
                    }
                }
            }
        }
    }
}
