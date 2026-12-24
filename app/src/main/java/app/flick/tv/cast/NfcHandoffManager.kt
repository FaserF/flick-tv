// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import de.faserf.cast.continuity.NfcHandoffRequest
import de.faserf.cast.continuity.NfcHandoffUriCodec
import de.faserf.common.FaserfLogger

enum class NfcToggleAction {
    PUSH,
    PULL,
}

/**
 * Handles 1-Tap NFC tag writing (`faserf-handoff://tap?target=...&room=...&mode=toggle`)
 * and incoming NDEF tap dispatch with haptic confirmation.
 */
object NfcHandoffManager {
    private const val TAG = "NfcHandoff"

    fun buildUri(targetId: String, roomName: String = "", mode: String = NfcHandoffUriCodec.MODE_TOGGLE): String =
        NfcHandoffUriCodec.encode(
            NfcHandoffRequest(
                target = targetId.ifBlank { "default" },
                room = roomName.takeIf { it.isNotBlank() },
                mode = mode,
            ),
        )

    fun buildNdefMessage(
        targetId: String,
        roomName: String = "",
        mode: String = NfcHandoffUriCodec.MODE_TOGGLE,
    ): NdefMessage {
        val uri = buildUri(targetId, roomName, mode)
        return NdefMessage(arrayOf(NdefRecord.createUri(uri)))
    }

    /** Resolves toggle/push/pull mode into a concrete [NfcToggleAction]. */
    fun resolveAction(
        request: NfcHandoffRequest,
        isCurrentlyPlayingOnTarget: Boolean,
    ): NfcToggleAction = when (request.mode.trim().lowercase()) {
        NfcHandoffUriCodec.MODE_PUSH -> NfcToggleAction.PUSH
        NfcHandoffUriCodec.MODE_PULL -> NfcToggleAction.PULL
        else -> if (isCurrentlyPlayingOnTarget) NfcToggleAction.PULL else NfcToggleAction.PUSH
    }

    fun parseIncomingIntent(intent: Intent?): NfcHandoffRequest? {
        if (intent == null) return null
        val dataUri = intent.dataString
        if (!dataUri.isNullOrBlank()) {
            NfcHandoffUriCodec.parse(dataUri)?.let { return it }
        }
        val rawMsgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)?.mapNotNull { it as? NdefMessage }?.toTypedArray()
        }
        rawMsgs?.forEach { msg ->
            msg.records.forEach { rec ->
                val uri = rec.toUri()?.toString() ?: return@forEach
                NfcHandoffUriCodec.parse(uri)?.let { return it }
            }
        }
        return null
    }

    fun writeTag(
        tag: Tag,
        targetId: String,
        roomName: String = "",
        mode: String = NfcHandoffUriCodec.MODE_TOGGLE,
    ): Result<String> = runCatching {
        val msg = buildNdefMessage(targetId, roomName, mode)
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            ndef.use {
                it.connect()
                check(it.isWritable) { "NFC tag is read-only" }
                check(it.maxSize >= msg.toByteArray().size) { "NFC tag capacity too small" }
                it.writeNdefMessage(msg)
            }
        } else {
            val formatable = NdefFormatable.get(tag)
                ?: throw IllegalStateException("NFC tag does not support NDEF")
            formatable.use {
                it.connect()
                it.format(msg)
            }
        }
        buildUri(targetId, roomName, mode)
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Failed writing NFC handoff tag: ${err.message}", err)
    }

    fun isNfcAvailable(context: Context): Boolean =
        runCatching { NfcAdapter.getDefaultAdapter(context)?.isEnabled == true }.getOrDefault(false)

    fun triggerHapticPulse(context: Context) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val mgr = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                mgr?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "NFC haptic pulse skipped: ${err.message}")
        }
    }
}
