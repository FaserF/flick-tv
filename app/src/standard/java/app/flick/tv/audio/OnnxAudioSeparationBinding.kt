// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.audio

import de.faserf.mediacore.engine.NoOpOnnxAudioSeparation
import de.faserf.mediahub.controller.OnnxAudioSeparationProvider

/**
 * Standard/TV-lean binding ensuring ZERO ONNX Runtime classes or native `.so` libraries enter non-fullFleet builds.
 */
object OnnxAudioSeparationBinding {
    fun register() {
        OnnxAudioSeparationProvider.install(NoOpOnnxAudioSeparation)
    }
}
