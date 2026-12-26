// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.ui.TvTextFieldKeyPolicy
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfTvTokens

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvInputRow(value: String, placeholder: String, buttonLabel: String, onValueChange: (String) -> Unit, onSubmit: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val browseFocus = remember { FocusRequester() }
    val editorFocus = remember { FocusRequester() }
    var isEditing by remember { mutableStateOf(false) }

    LaunchedEffect(isEditing) {
        if (isEditing) {
            runCatching { editorFocus.requestFocus() }
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!isEditing) {
            Surface(
                onClick = { isEditing = true },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(PluginStoreDesign.PillRadius)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = PluginStoreDesign.PillFill,
                    focusedContainerColor = PluginStoreDesign.SurfaceElevated,
                    contentColor = Color.White,
                    focusedContentColor = Color.White,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, PluginStoreDesign.CardBorder)),
                    focusedBorder = Border(BorderStroke(2.dp, Color.White)),
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(browseFocus)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (TvTextFieldKeyPolicy.resolveKeyDown(false, ev.nativeKeyEvent.keyCode, ev.nativeKeyEvent.unicodeChar, singleLine = true, repeatCount = ev.nativeKeyEvent.repeatCount)) {
                            TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT -> { isEditing = true; true }
                            TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT_AND_TYPE -> { onValueChange(value + ev.nativeKeyEvent.unicodeChar.toChar()); isEditing = true; true }
                            else -> false
                        }
                    },
            ) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = value.ifEmpty { placeholder },
                        color = if (value.isEmpty()) Color.White.copy(alpha = 0.48f) else Color.White,
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }
            }
        } else {
            GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(PluginStoreDesign.PillRadius), modifier = Modifier.weight(1f)) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (value.isEmpty()) Text(placeholder, color = Color.White.copy(alpha = 0.48f), fontSize = 13.sp)
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                        cursorBrush = SolidColor(PluginStoreDesign.AccentPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(editorFocus)
                            .onPreInterceptKeyBeforeSoftKeyboard { ev ->
                                if (ev.type == KeyEventType.KeyDown && TvTextFieldKeyPolicy.resolveKeyDown(true, ev.nativeKeyEvent.keyCode) == TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT) {
                                    isEditing = false
                                    runCatching { browseFocus.requestFocus() }
                                    true
                                } else false
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (TvTextFieldKeyPolicy.resolveKeyDown(true, ev.nativeKeyEvent.keyCode)) {
                                    TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT -> { isEditing = false; runCatching { browseFocus.requestFocus() }; true }
                                    TvTextFieldKeyPolicy.KeyAction.SUBMIT_AND_EXIT -> { isEditing = false; onSubmit(); runCatching { browseFocus.requestFocus() }; true }
                                    else -> false
                                }
                            },
                    )
                }
            }
        }
        TvPillButton(buttonLabel, Icons.Default.AutoAwesome, true, onSubmit)
    }
}

@Composable
internal fun TvPillButton(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(PluginStoreDesign.PillRadius)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) PluginStoreDesign.AccentPrimary.copy(alpha = 0.28f) else PluginStoreDesign.PillFill,
            focusedContainerColor = FaserfTvTokens.FocusFill,
            contentColor = Color.White,
            focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (selected) PluginStoreDesign.AccentPrimary else PluginStoreDesign.CardBorder)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = FaserfTvTokens.FocusScale),
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
