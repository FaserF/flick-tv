// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry

/**
 * Composite app identifier `(packageName, userSerial)` distinguishing Personal
 * (`userSerial == 0L`) from Work / Private Space clones of the same package.
 *
 * Compact string encoding stays 100% backwards-compatible with legacy
 * package-only lists: `"pkg"` when `userSerial == 0L`, `"pkg|serial"` otherwise.
 */
data class PhoneAppRef(
    val packageName: String,
    val userSerial: Long = 0L,
) {
    fun encode(): String = if (userSerial > 0L) "$packageName|$userSerial" else packageName

    companion object {
        fun fromEntry(entry: AppEntry): PhoneAppRef =
            PhoneAppRef(entry.packageName, entry.userSerial.coerceAtLeast(0L))

        fun parse(raw: String): PhoneAppRef {
            val sep = raw.indexOf('|')
            if (sep <= 0) return PhoneAppRef(raw, 0L)
            val pkg = raw.substring(0, sep)
            val serial = raw.substring(sep + 1).toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            return PhoneAppRef(pkg, serial)
        }

        fun matches(packageName: String, userSerial: Long, rawEncoded: String): Boolean {
            val parsed = parse(rawEncoded)
            return parsed.packageName == packageName && parsed.userSerial == userSerial.coerceAtLeast(0L)
        }
    }
}

/**
 * Builds a packageName -> [AppEntry] map that ALWAYS prefers Personal profile
 * entries (`!isWorkProfile && !isPrivateSpace && userSerial == 0L`) so legacy
 * package-only lookups can never be overwritten by a Work Profile clone.
 */
fun buildPersonalPreferredMap(apps: List<AppEntry>): Map<String, AppEntry> {
    val map = HashMap<String, AppEntry>(apps.size)
    // Pass 1: Personal entries win unconditionally.
    for (entry in apps) {
        if (!entry.isWorkProfile && !entry.isPrivateSpace && entry.userSerial == 0L) {
            map.putIfAbsent(entry.packageName, entry)
        }
    }
    // Pass 2: Any remaining non-private entries (e.g. Work-only apps).
    for (entry in apps) {
        if (!entry.isPrivateSpace) {
            map.putIfAbsent(entry.packageName, entry)
        }
    }
    return map
}

/**
 * Builds an exact `(packageName, userSerial)` -> [AppEntry] map for zero-collision
 * multi-profile resolution across Home Grid, Dock, and Folders.
 */
fun buildProfileEntryMap(apps: List<AppEntry>): Map<PhoneAppRef, AppEntry> {
    val map = HashMap<PhoneAppRef, AppEntry>(apps.size)
    for (entry in apps) {
        if (!entry.isPrivateSpace) {
            map.putIfAbsent(PhoneAppRef.fromEntry(entry), entry)
        }
    }
    return map
}

/**
 * Resolves an [AppEntry] strictly by `(packageName, userSerial)` first; only falls
 * back to the Personal-preferred map when `userSerial == 0L` (legacy refs).
 */
fun resolveProfileEntry(
    packageName: String,
    userSerial: Long,
    byRef: Map<PhoneAppRef, AppEntry>,
    personalByPkg: Map<String, AppEntry>,
): AppEntry? {
    val normalized = userSerial.coerceAtLeast(0L)
    byRef[PhoneAppRef(packageName, normalized)]?.let { return it }
    return if (normalized == 0L) personalByPkg[packageName] else null
}

fun resolveEncodedProfileEntry(
    encodedRef: String,
    byRef: Map<PhoneAppRef, AppEntry>,
    personalByPkg: Map<String, AppEntry>,
): AppEntry? {
    val ref = PhoneAppRef.parse(encodedRef)
    return resolveProfileEntry(ref.packageName, ref.userSerial, byRef, personalByPkg)
}
