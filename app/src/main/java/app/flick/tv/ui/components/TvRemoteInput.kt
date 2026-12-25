package app.flick.tv.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.*
import androidx.compose.runtime.Stable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Screen-scoped coordinator owning a single [LifecycleEventObserver] and window-focus
 * listener instead of attaching 30–60+ observers (one per visible TV card) while scrolling.
 */
@Stable
internal class TvRemotePressCoordinator {
    private var activePress: SurfacePress? = null
    private var activeSource: MutableInteractionSource? = null

    fun register(press: SurfacePress, source: MutableInteractionSource) {
        if (activePress !== press) {
            cancelActive()
            activePress = press
            activeSource = source
        }
    }

    fun unregister(press: SurfacePress) {
        if (activePress === press) {
            activePress = null
            activeSource = null
        }
    }

    fun cancelActive() {
        val press = activePress
        val source = activeSource
        activePress = null
        activeSource = null
        if (press != null && source != null) {
            press.cancel(source)
        }
    }
}

internal val LocalTvRemotePressCoordinator = staticCompositionLocalOf<TvRemotePressCoordinator?> { null }

@Composable
internal fun ProvideTvRemotePressCoordinator(content: @Composable () -> Unit) {
    val coordinator = remember { TvRemotePressCoordinator() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(coordinator, windowFocused) {
        if (!windowFocused) coordinator.cancelActive()
    }
    DisposableEffect(coordinator, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                coordinator.cancelActive()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            coordinator.cancelActive()
        }
    }
    CompositionLocalProvider(LocalTvRemotePressCoordinator provides coordinator, content = content)
}

/** Cancels a physical press when its control loses ownership of input. */
@Composable
internal fun Modifier.tvRemoteInput(
    interactions: MutableInteractionSource,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
): Modifier {
    val input = remember { SurfacePress() }
    val latestClick by rememberUpdatedState(onClick)
    val latestLongClick by rememberUpdatedState(onLongClick)
    val scope = rememberCoroutineScope()
    val holdTimeout = LocalViewConfiguration.current.longPressTimeoutMillis
    val coordinator = LocalTvRemotePressCoordinator.current
    if (coordinator == null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(input, windowFocused) { if (!windowFocused) input.cancel(interactions) }
        DisposableEffect(input, interactions, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                    input.cancel(interactions)
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                input.cancel(interactions)
            }
        }
    } else {
        DisposableEffect(input, interactions, coordinator) {
            onDispose {
                coordinator.unregister(input)
                input.cancel(interactions)
            }
        }
    }
    return this
            .onFocusChanged {
                if (!it.isFocused) {
                    coordinator?.unregister(input)
                    input.cancel(interactions)
                }
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                val code = native.keyCode
                if (code !in activationKeys) false
                else {
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            val action = latestLongClick
                            if (native.isLongPress) {
                                if (action != null && input.gesture.longPressForKey(code)) {
                                    input.cancel(interactions)
                                    action()
                                }
                            } else {
                                val token = input.gesture.down(code, native.repeatCount)
                                if (token != null) {
                                    coordinator?.register(input, interactions)
                                    input.feedback = PressInteraction.Press(Offset.Zero).also { interactions.tryEmit(it) }
                                    if (latestLongClick != null) input.timeout = scope.launch {
                                        delay(holdTimeout)
                                        input.timeout = null
                                        val heldAction = latestLongClick
                                        if (heldAction != null && input.gesture.longPress(token)) {
                                            // A dialog can take the release without clearing this window's focus.
                                            coordinator?.unregister(input)
                                            input.cancel(interactions)
                                            heldAction()
                                        }
                                    }
                                }
                            }
                        }
                        KeyEventType.KeyUp -> {
                            when (input.gesture.up(code, cancelled = native.isCanceled)) {
                                RemotePress.Release.Ignored -> Unit
                                RemotePress.Release.Consumed -> {
                                    input.timeout?.cancel()
                                    input.timeout = null
                                    coordinator?.unregister(input)
                                    input.finish(interactions, cancelled = true)
                                }
                                RemotePress.Release.Click -> {
                                    input.timeout?.cancel()
                                    input.timeout = null
                                    coordinator?.unregister(input)
                                    input.finish(interactions, cancelled = false)
                                    latestClick()
                                }
                            }
                        }
                    }
                    true
                }
            }
}

/** Visual feedback follows the same cancellation boundary as the gesture and its timeout. */
internal class SurfacePress {
    val gesture = RemotePress()
    var feedback: PressInteraction.Press? = null
    var timeout: Job? = null

    fun finish(source: MutableInteractionSource, cancelled: Boolean) {
        feedback?.let { press ->
            source.tryEmit(if (cancelled) PressInteraction.Cancel(press) else PressInteraction.Release(press))
        }
        feedback = null
    }

    fun cancel(source: MutableInteractionSource) {
        timeout?.cancel()
        timeout = null
        gesture.cancel()
        finish(source, cancelled = true)
    }
}

private val activationKeys = setOf(
    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
    android.view.KeyEvent.KEYCODE_ENTER,
    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
    android.view.KeyEvent.KEYCODE_BUTTON_A,
    android.view.KeyEvent.KEYCODE_BUTTON_SELECT,
)
