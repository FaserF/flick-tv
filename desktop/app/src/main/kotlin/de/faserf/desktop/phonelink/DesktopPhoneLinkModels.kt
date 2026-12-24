// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.phonelink

/** Pure JVM models for Dual-Path Windows Link (Phone Link) across Desktop, Android, and Hub. */
data class LinkedDevice(
    val deviceId: String,
    val name: String,
    val platform: String = "android",
    val host: String = "",
    val port: Int = 8766,
    val online: Boolean = false,
    val directLan: Boolean = false,
    val batteryPct: Int? = null,
    val charging: Boolean = false,
    val networkType: String = "",
    val ringerMode: String = "normal",
    val dndOn: Boolean = false,
)

data class PhoneNotificationItem(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val timestampMs: Long = 0L,
    val hasInlineReply: Boolean = false,
)

enum class CommsChannel(val label: String) {
    ALL("All"),
    SMS("SMS"),
    WHATSAPP("WhatsApp"),
    TELEGRAM("Telegram"),
    SIGNAL("Signal"),
    CALLS("Calls"),
}

data class UnifiedCommsThread(
    val threadId: String,
    val channel: CommsChannel,
    val title: String,
    val sender: String,
    val preview: String,
    val timestampMs: Long = 0L,
    val hasInlineReply: Boolean = true,
)

data class PhoneCallEntry(
    val number: String,
    val name: String,
    val type: String,
    val dateMs: Long = 0L,
    val durationSec: Long = 0L,
)

data class IncomingCallAlert(
    val number: String,
    val state: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class PhonePhotoItem(
    val id: String,
    val name: String,
    val mime: String = "image/jpeg",
    val sizeBytes: Long = 0L,
    val dateAddedSec: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val thumbBytes: ByteArray? = null,
)

data class RemoteFileItem(
    val name: String,
    val folder: String,
    val sizeBytes: Long = 0L,
    val modifiedMs: Long = 0L,
)

data class PhoneLinkState(
    val devices: List<LinkedDevice> = emptyList(),
    val selectedDeviceId: String = "",
    val notifications: List<PhoneNotificationItem> = emptyList(),
    val threads: List<UnifiedCommsThread> = emptyList(),
    val calls: List<PhoneCallEntry> = emptyList(),
    val incomingCall: IncomingCallAlert? = null,
    val photos: List<PhonePhotoItem> = emptyList(),
    val files: List<RemoteFileItem> = emptyList(),
    val currentFolder: String = "download",
    val clipboardText: String = "",
    val autoClipboardSync: Boolean = false,
    val streaming: Boolean = false,
    val streamSessionId: String = "",
    val latestFrameBytes: ByteArray? = null,
    val frameProtected: Boolean = false,
    val statusNote: String = "",
    val telegramApprovalRequired: Boolean = false,
    val pendingSessionId: String = "",
)
