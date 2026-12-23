package de.faserf.desktop.windows

/**
 * Crash-recovery record for Windows display mode and HDR changes under
 * `HKCU\Software\FaserF\SmartHomeLauncher\DisplayModeOverride`.
 *
 * Mode and HDR are independent operations ([Kind]), each guarded by a durable marker written AFTER its
 * originals. Failed recoveries become takeover-eligible; conflicting replacements stage in the alternate
 * slot under a pending handoff so a crash between selector switch and OS apply still recovers both.
 */
object DisplayRecovery {
    interface Backend {
        fun recordExists(): Boolean
        fun readDword(name: String): Long?
        fun readString(name: String): String?
        fun writeDword(name: String, value: Long): Boolean
        fun writeString(name: String, value: String): Boolean
        fun isDevicePresent(device: String): Boolean
        fun restoreMode(device: String, width: Long, height: Long, refreshRate: Long): Boolean
        fun restoreHdr(device: String, enabled: Boolean): Boolean
        fun clearMarker(name: String): Boolean
        fun deleteRecord(): Boolean
    }

    const val KEY = "Software\\FaserF\\SmartHomeLauncher\\DisplayModeOverride"
    const val VERSION = "Version"
    const val LEGACY_DEVICE_NAME = "DeviceName"
    const val ORIGINAL_WIDTH = "OriginalWidth"
    const val ORIGINAL_HEIGHT = "OriginalHeight"
    const val ORIGINAL_REFRESH_RATE = "OriginalRefreshRate"
    const val ORIGINAL_HDR = "OriginalHDREnabled"
    const val ORIGINAL_WIDTH_ALTERNATE = "OriginalWidthAlternate"
    const val ORIGINAL_HEIGHT_ALTERNATE = "OriginalHeightAlternate"
    const val ORIGINAL_REFRESH_RATE_ALTERNATE = "OriginalRefreshRateAlternate"
    const val ORIGINAL_HDR_ALTERNATE = "OriginalHDREnabledAlternate"
    private const val RECOVERY_VERSION = 1L

    enum class Kind(
        val marker: String,
        val takeover: String,
        val slot: String,
        val previousSlot: String,
        val handoff: String,
        val deviceName: String,
        val deviceNameAlternate: String,
    ) {
        MODE(
            "ModeChanged", "ModeTakeoverEligible", "ModeRecoverySlot", "ModePreviousRecoverySlot",
            "ModeHandoffPending", "ModeDeviceName", "ModeDeviceNameAlternate",
        ),
        HDR(
            "HDRChanged", "HDRTakeoverEligible", "HDRRecoverySlot", "HDRPreviousRecoverySlot",
            "HDRHandoffPending", "HDRDeviceName", "HDRDeviceNameAlternate",
        ),
        ;

        val sibling: Kind get() = if (this == MODE) HDR else MODE
    }

    val VALUES: List<String> = listOf(VERSION, LEGACY_DEVICE_NAME) +
        Kind.entries.flatMap {
            listOf(it.deviceName, it.marker, it.takeover, it.slot, it.deviceNameAlternate, it.handoff, it.previousSlot)
        } +
        listOf(ORIGINAL_REFRESH_RATE, ORIGINAL_WIDTH, ORIGINAL_HEIGHT, ORIGINAL_HDR) +
        listOf(ORIGINAL_REFRESH_RATE_ALTERNATE, ORIGINAL_WIDTH_ALTERNATE, ORIGINAL_HEIGHT_ALTERNATE, ORIGINAL_HDR_ALTERNATE)

    private data class Original(
        val device: String,
        val width: Long = 0,
        val height: Long = 0,
        val refreshRate: Long = 0,
        val hdr: Long = 0,
    )

    private class Request(val original: Original, val previous: Original?)

    fun prepareMode(backend: Backend, device: String, width: Long, height: Long, refreshRate: Long): Boolean {
        if (device.isEmpty() || width <= 0L || height <= 0L || refreshRate <= 0L) return false
        return prepare(backend, Kind.MODE, Original(device, width, height, refreshRate))
    }

    fun prepareHdr(backend: Backend, device: String, enabled: Boolean): Boolean {
        if (device.isEmpty()) return false
        return prepare(backend, Kind.HDR, Original(device, hdr = if (enabled) 1 else 0))
    }

    fun finalize(backend: Backend, kind: Kind, osApplySucceeded: Boolean): Boolean {
        val pending = handoffPending(backend, kind) ?: return false
        return if (osApplySucceeded) {
            !pending || backend.writeDword(kind.handoff, 0)
        } else if (pending) {
            rollbackHandoff(backend, kind)
        } else {
            complete(backend, kind)
        }
    }

    fun complete(backend: Backend, kind: Kind): Boolean {
        if (!backend.writeDword(kind.handoff, 0) || !backend.writeDword(kind.takeover, 0) || !backend.clearMarker(kind.marker)) {
            return false
        }
        deleteRecordIfNoMarkedOperations(backend)
        return true
    }

    fun markTakeoverEligible(backend: Backend, kind: Kind): Boolean = backend.writeDword(kind.takeover, 1)

    fun recover(backend: Backend, modeLive: Boolean = false, hdrLive: Boolean = false): Boolean {
        if (!backend.recordExists()) return false
        val version = backend.readDword(VERSION)
        val versioned = version != null
        if (versioned && version != RECOVERY_VERSION) {
            backend.deleteRecord()
            return false
        }
        if (!versioned && backend.readString(LEGACY_DEVICE_NAME) == null) {
            backend.deleteRecord()
            return false
        }
        val mode = requested(backend, Kind.MODE, versioned, modeLive)
        val hdr = requested(backend, Kind.HDR, versioned, hdrLive)
        val recoverMode = mode != null && !modeLive
        val recoverHdr = hdr != null && !hdrLive
        if (!recoverMode && !recoverHdr) {
            deleteRecordIfNoMarkedOperations(backend)
            return false
        }
        var completed = true
        if (recoverMode && !recoverOperation(backend, Kind.MODE, mode)) completed = false
        if (recoverHdr && !recoverOperation(backend, Kind.HDR, hdr)) completed = false
        return completed
    }

    private fun prepare(backend: Backend, kind: Kind, original: Original): Boolean {
        if (!preserveValidSiblingOrClear(backend, kind.sibling)) return false
        val existing = readMarked(backend, kind)
        if (existing != null) return stageReplacement(backend, kind, existing.first, existing.second, original)
        if (!backend.clearMarker(kind.marker)) return false
        return backend.writeDword(VERSION, RECOVERY_VERSION) &&
            writeOriginal(backend, kind, false, original) &&
            backend.writeDword(kind.handoff, 0) &&
            backend.writeDword(kind.takeover, 0) &&
            backend.writeDword(kind.slot, 0) &&
            backend.writeDword(kind.marker, 1)
    }

    private fun stageReplacement(
        backend: Backend,
        kind: Kind,
        existingOriginal: Original,
        existingAlternate: Boolean,
        original: Original,
    ): Boolean {
        val pending = handoffPending(backend, kind)
        if (pending == null || pending) return false
        if (existingOriginal == original) return backend.writeDword(kind.takeover, 0)
        if (backend.readDword(kind.takeover) != 1L) return false
        val alternate = !existingAlternate
        val staged = backend.writeDword(VERSION, RECOVERY_VERSION) &&
            writeOriginal(backend, kind, alternate, original) &&
            backend.writeDword(kind.previousSlot, if (existingAlternate) 1 else 0) &&
            backend.writeDword(kind.takeover, 0)
        if (!staged) return false
        if (!backend.writeDword(kind.handoff, 1)) {
            markTakeoverEligible(backend, kind)
            return false
        }
        if (!backend.writeDword(kind.slot, if (alternate) 1 else 0)) {
            rollbackHandoff(backend, kind)
            return false
        }
        return true
    }

    private fun writeOriginal(backend: Backend, kind: Kind, alternate: Boolean, original: Original): Boolean {
        if (!backend.writeString(if (alternate) kind.deviceNameAlternate else kind.deviceName, original.device)) return false
        return when (kind) {
            Kind.MODE -> backend.writeDword(if (alternate) ORIGINAL_WIDTH_ALTERNATE else ORIGINAL_WIDTH, original.width) &&
                backend.writeDword(if (alternate) ORIGINAL_HEIGHT_ALTERNATE else ORIGINAL_HEIGHT, original.height) &&
                backend.writeDword(if (alternate) ORIGINAL_REFRESH_RATE_ALTERNATE else ORIGINAL_REFRESH_RATE, original.refreshRate)
            Kind.HDR -> backend.writeDword(if (alternate) ORIGINAL_HDR_ALTERNATE else ORIGINAL_HDR, original.hdr)
        }
    }

    private fun requested(backend: Backend, kind: Kind, versioned: Boolean, live: Boolean): Request? {
        val marker = backend.readDword(kind.marker)
        val request = if (marker == 1L) readRequest(backend, kind, versioned) else null
        if (!live && (marker == null || marker > 1 || (marker == 1L && request == null))) {
            backend.clearMarker(kind.marker)
        }
        return request
    }

    private fun readRequest(backend: Backend, kind: Kind, versioned: Boolean): Request? {
        if (!versioned) return readValues(backend, kind, LEGACY_DEVICE_NAME, alternate = false)?.let { Request(it, null) }
        return when (handoffPending(backend, kind)) {
            null -> null
            true -> storedSlot(backend, kind.previousSlot)?.let { prevAlt ->
                val replacement = readSlot(backend, kind, !prevAlt)
                val previous = readSlot(backend, kind, prevAlt)
                if (replacement != null && previous != null) Request(replacement, previous) else null
            }
            false -> readMarked(backend, kind)?.let { Request(it.first, null) }
        }
    }

    private fun recoverOperation(backend: Backend, kind: Kind, request: Request): Boolean {
        val restored = restore(backend, kind, request.original)
        val previous = request.previous
        if (previous != null) {
            val prevRestored = restore(backend, kind, previous)
            if (!restored || !prevRestored || !complete(backend, kind)) {
                rollbackHandoff(backend, kind)
                return false
            }
            return true
        }
        if (!restored || !complete(backend, kind)) {
            markTakeoverEligible(backend, kind)
            return false
        }
        return true
    }

    private fun restore(backend: Backend, kind: Kind, original: Original): Boolean {
        if (!backend.isDevicePresent(original.device)) return false
        return when (kind) {
            Kind.MODE -> backend.restoreMode(original.device, original.width, original.height, original.refreshRate)
            Kind.HDR -> backend.restoreHdr(original.device, original.hdr != 0L)
        }
    }

    private fun readValues(backend: Backend, kind: Kind, deviceValue: String, alternate: Boolean): Original? {
        val device = backend.readString(deviceValue) ?: return null
        return when (kind) {
            Kind.MODE -> {
                val w = backend.readDword(if (alternate) ORIGINAL_WIDTH_ALTERNATE else ORIGINAL_WIDTH)?.takeIf { it > 0 } ?: return null
                val h = backend.readDword(if (alternate) ORIGINAL_HEIGHT_ALTERNATE else ORIGINAL_HEIGHT)?.takeIf { it > 0 } ?: return null
                val r = backend.readDword(if (alternate) ORIGINAL_REFRESH_RATE_ALTERNATE else ORIGINAL_REFRESH_RATE)?.takeIf { it > 0 } ?: return null
                Original(device, w, h, r)
            }
            Kind.HDR -> {
                val hdr = backend.readDword(if (alternate) ORIGINAL_HDR_ALTERNATE else ORIGINAL_HDR)?.takeIf { it <= 1 } ?: return null
                Original(device, hdr = hdr)
            }
        }
    }

    private fun readSlot(backend: Backend, kind: Kind, alternate: Boolean): Original? =
        readValues(backend, kind, if (alternate) kind.deviceNameAlternate else kind.deviceName, alternate)

    private fun readMarked(backend: Backend, kind: Kind): Pair<Original, Boolean>? {
        if (backend.readDword(VERSION) != RECOVERY_VERSION || backend.readDword(kind.marker) != 1L) return null
        val slot = backend.readDword(kind.slot) ?: 0L
        if (slot > 1) return null
        val alt = slot == 1L
        return readSlot(backend, kind, alt)?.let { it to alt }
    }

    private fun handoffPending(backend: Backend, kind: Kind): Boolean? {
        val value = backend.readDword(kind.handoff) ?: return false
        return if (value > 1) null else value == 1L
    }

    private fun storedSlot(backend: Backend, name: String): Boolean? =
        backend.readDword(name)?.takeIf { it <= 1 }?.let { it == 1L }

    private fun rollbackHandoff(backend: Backend, kind: Kind): Boolean {
        val prevAlt = storedSlot(backend, kind.previousSlot) ?: return false
        return backend.writeDword(kind.slot, if (prevAlt) 1 else 0) &&
            markTakeoverEligible(backend, kind) &&
            backend.writeDword(kind.handoff, 0)
    }

    private fun preserveValidSiblingOrClear(backend: Backend, sibling: Kind): Boolean {
        val marker = backend.readDword(sibling.marker) ?: return backend.writeDword(sibling.marker, 0)
        if (marker == 0L) return true
        if (marker == 1L && readMarked(backend, sibling) != null) return true
        return backend.clearMarker(sibling.marker)
    }

    private fun deleteRecordIfNoMarkedOperations(backend: Backend): Boolean {
        if (backend.readDword(Kind.MODE.marker) != 0L || backend.readDword(Kind.HDR.marker) != 0L) return false
        backend.deleteRecord()
        return true
    }
}
