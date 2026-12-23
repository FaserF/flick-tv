package de.faserf.cinema.engine.mpv

import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Exports Android's platform trusted CA certificates to a content-addressed PEM file
 * so FFmpeg's static OpenSSL verifies HTTPS streams.
 */
internal object TrustedRoots {
    private var cachedPem: ByteArray? = null

    @Synchronized
    fun pemFile(directory: File): File {
        val bytes = cachedPem ?: run {
            val roots = platformTrustManager().acceptedIssuers
            check(roots.isNotEmpty()) { "Platform trust manager reports no accepted root certificates" }
            pem(roots.asList()).toByteArray(Charsets.UTF_8).also { cachedPem = it }
        }
        return contentFile(directory, bytes)
    }

    fun contentFile(directory: File, bytes: ByteArray): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        val file = File(directory, "tls-roots-$hash.pem")
        if (file.isFile && file.length() == bytes.size.toLong()) return file
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Cannot create TLS roots directory: ${directory.absolutePath}")
        }
        val partial = File.createTempFile(file.name, ".partial", directory)
        try {
            partial.writeBytes(bytes)
            if (!partial.renameTo(file)) {
                throw IOException("Cannot rename ${partial.absolutePath} to ${file.absolutePath}")
            }
        } finally {
            if (partial.exists()) partial.delete()
        }
        return file
    }

    private fun platformTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
        return factory.trustManagers.filterIsInstance<X509TrustManager>().single()
    }

    fun pem(certificates: List<X509Certificate>): String = buildString {
        val encoder = Base64.getEncoder()
        for (certificate in certificates) {
            append("-----BEGIN CERTIFICATE-----\n")
            for (line in encoder.encodeToString(certificate.encoded).chunked(64)) {
                append(line).append('\n')
            }
            append("-----END CERTIFICATE-----\n")
        }
    }
}
