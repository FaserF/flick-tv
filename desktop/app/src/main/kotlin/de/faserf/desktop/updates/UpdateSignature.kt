package de.faserf.desktop.updates

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Cryptographic verification for Windows updates:
 * - Ed25519 signature verification (raw 32-byte public key + 64-byte signature, base64 encoded).
 * - SHA-256 verification and `SHA256SUMS.txt` parsing for GitHub Releases artifacts.
 */
object UpdateSignature {
    private val X509_HEADER = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

    fun verify(file: Path, signature: String, publicKey: String): Boolean {
        val bytes = Base64.getDecoder().decode(signature.trim())
        require(bytes.size == 64) { "An Ed25519 signature must be 64 bytes, not ${bytes.size}" }
        val verifier = Signature.getInstance("Ed25519")
        verifier.initVerify(parsePublicKey(publicKey))
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                verifier.update(buffer, 0, read)
            }
        }
        return verifier.verify(bytes)
    }

    fun sha256Hex(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256(file: Path, expectedHex: String): Boolean =
        sha256Hex(file).equals(expectedHex.trim().removePrefix("sha256:"), ignoreCase = true)

    /** Parses standard `SHA256SUMS.txt` lines (`<64-hex>  <filename>` or `<64-hex> *<filename>`). */
    fun parseSha256Sums(content: String): Map<String, String> = buildMap {
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val match = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""").matchEntire(line) ?: continue
            val hash = match.groupValues[1].lowercase()
            val name = match.groupValues[2].trim()
            put(name, hash)
        }
    }

    private fun parsePublicKey(base64: String): PublicKey {
        val raw = Base64.getDecoder().decode(base64.trim())
        require(raw.size == 32) { "An Ed25519 public key must be 32 bytes, not ${raw.size}" }
        return KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(X509_HEADER + raw))
    }
}
