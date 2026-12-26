// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.ui.TvTextFieldKeyPolicy
import kotlinx.coroutines.delay

/**
 * Canonical Android TV remote- & keyboard-friendly editable text field.
 *
 * - **Browse mode (default):** Behaves like a crisp focusable TV pill so D-pad arrows never get trapped.
 * - **Edit mode:** Activated with OK/Enter/click or immediately by typing on a hardware keyboard.
 * - **Clean exit:** Back/Escape leaves edit mode & hides the soft keyboard first; Enter submits.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvEditableTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    leadingIcon: ImageVector? = null,
    singleLine: Boolean = true,
    secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    shape: Shape = RoundedCornerShape(999.dp),
    accentColor: Color = M3ExpressiveTokens.AccentPrimary,
    onEditingChanged: (Boolean) -> Unit = {},
    onSubmit: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onMoveUp: (() -> Unit)? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val editorFocus = remember { FocusRequester() }
    var isEditing by remember { mutableStateOf(false) }
    var isBrowseFocused by remember { mutableStateOf(false) }
    var shouldRestoreBrowseFocus by remember { mutableStateOf(false) }

    fun setEditing(next: Boolean, restoreFocus: Boolean = false) {
        if (isEditing == next) return
        isEditing = next
        onEditingChanged(next)
        if (!next) {
            keyboard?.hide()
            if (restoreFocus) shouldRestoreBrowseFocus = true
        }
    }

    LaunchedEffect(isEditing) {
        if (isEditing) {
            delay(30L)
            runCatching { editorFocus.requestFocus() }
            keyboard?.show()
        } else if (shouldRestoreBrowseFocus) {
            shouldRestoreBrowseFocus = false
            delay(20L)
            runCatching { focusRequester.requestFocus() }
        }
    }

    val containerColor = when {
        isEditing -> Color(0xFF0F172A)
        isBrowseFocused -> Color(0x33FFFFFF)
        else -> Color(0xB30F172A)
    }
    val borderColor = when {
        isEditing -> accentColor
        isBrowseFocused -> Color.White.copy(alpha = 0.94f)
        else -> Color.White.copy(alpha = 0.24f)
    }

    if (!isEditing) {
        Surface(
            onClick = { setEditing(true) },
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { isBrowseFocused = it.isFocused }
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val action = TvTextFieldKeyPolicy.resolveKeyDown(
                        isEditing = false,
                        keyCode = ev.nativeKeyEvent.keyCode,
                        unicodeChar = ev.nativeKeyEvent.unicodeChar,
                        singleLine = singleLine,
                        repeatCount = ev.nativeKeyEvent.repeatCount,
                    )
                    when (action) {
                        TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT -> {
                            setEditing(true)
                            true
                        }
                        TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT_AND_TYPE -> {
                            val ch = ev.nativeKeyEvent.unicodeChar.toChar()
                            onValueChange(value + ch)
                            setEditing(true)
                            true
                        }
                        else -> false
                    }
                },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = containerColor,
                contentColor = Color.White,
                focusedContainerColor = Color(0xFF17223B),
                focusedContentColor = Color.White,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, borderColor), shape = shape),
                focusedBorder = Border(BorderStroke(2.dp, Color.White.copy(alpha = 0.94f)), shape = shape),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingIcon != null) {
                    Icon(
                        leadingIcon,
                        contentDescription = null,
                        tint = if (isBrowseFocused) Color.White else Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                val displayText = when {
                    value.isEmpty() -> placeholder
                    secret -> "•".repeat(value.length.coerceAtMost(16))
                    else -> value
                }
                Text(
                    text = displayText,
                    color = if (value.isEmpty()) Color(0x99CBD5E1) else Color.White,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isBrowseFocused) {
                    Text(
                        text = "OK",
                        color = Color(0xFF070C18),
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.88f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clip(shape)
                .background(containerColor)
                .border(2.dp, borderColor, shape)
                .padding(horizontal = 18.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(placeholder, color = Color(0x99CBD5E1), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (secret) KeyboardType.Password else keyboardType,
                        imeAction = imeAction,
                    ),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            setEditing(false, restoreFocus = onMoveDown == null)
                            onSubmit?.invoke()
                        },
                        onDone = {
                            setEditing(false, restoreFocus = true)
                            onSubmit?.invoke()
                        },
                    ),
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                    cursorBrush = SolidColor(accentColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(editorFocus)
                        .focusable()
                        .onFocusChanged { fs ->
                            if (!fs.isFocused && isEditing) setEditing(false)
                        }
                        .onPreInterceptKeyBeforeSoftKeyboard { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreInterceptKeyBeforeSoftKeyboard false
                            when (TvTextFieldKeyPolicy.resolveKeyDown(isEditing = true, keyCode = ev.nativeKeyEvent.keyCode, singleLine = singleLine)) {
                                TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT -> {
                                    setEditing(false, restoreFocus = true)
                                    true
                                }
                                else -> false
                            }
                        }
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (TvTextFieldKeyPolicy.resolveKeyDown(isEditing = true, keyCode = ev.nativeKeyEvent.keyCode, singleLine = singleLine)) {
                                TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT -> {
                                    setEditing(false, restoreFocus = true)
                                    true
                                }
                                TvTextFieldKeyPolicy.KeyAction.SUBMIT_AND_EXIT -> {
                                    setEditing(false, restoreFocus = onMoveDown == null)
                                    onSubmit?.invoke()
                                    true
                                }
                                TvTextFieldKeyPolicy.KeyAction.EXIT_AND_MOVE_DOWN -> {
                                    setEditing(false)
                                    if (onMoveDown != null) onMoveDown() else focusManager.moveFocus(FocusDirection.Down)
                                    true
                                }
                                TvTextFieldKeyPolicy.KeyAction.EXIT_AND_MOVE_UP -> {
                                    setEditing(false)
                                    if (onMoveUp != null) onMoveUp() else focusManager.moveFocus(FocusDirection.Up)
                                    true
                                }
                                else -> false
                            }
                        },
                )
            }
        }
    }
}

/** Pre-configured pill search bar using [TvEditableTextField] with Search icon & IME Search action. */
@Composable
fun TvSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onEditingChanged: (Boolean) -> Unit = {},
    onSubmit: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    TvEditableTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = placeholder,
        leadingIcon = Icons.Rounded.Search,
        singleLine = true,
        imeAction = ImeAction.Search,
        focusRequester = focusRequester,
        onEditingChanged = onEditingChanged,
        onSubmit = onSubmit,
        onMoveDown = onMoveDown,
        modifier = modifier,
    )
}
