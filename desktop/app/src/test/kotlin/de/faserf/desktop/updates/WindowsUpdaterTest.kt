package de.faserf.desktop.updates

import com.sun.net.httpserver.HttpServer
import de.faserf.desktop.windows.LauncherWindowsSupport
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsUpdaterTest {
    private val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val otherKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val installer = Random(42).nextBytes(200_000)
    private val installerSha256 = MessageDigest.getInstance("SHA-256").digest(installer).joinToString("") { "%02x".format(it) }
    private val directory = createTempDirectory("smarthome-updater-test")
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private var feed = ""

    init {
        server.createContext("/appcast.xml") { exchange ->
            val body = feed.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/${LauncherWindowsSupport.INSTALLER_NAME}") { exchange ->
            exchange.sendResponseHeaders(200, installer.size.toLong())
            exchange.responseBody.use { it.write(installer) }
        }
        server.createContext("/SHA256SUMS.txt") { exchange ->
            val body = "$installerSha256  ${LauncherWindowsSupport.INSTALLER_NAME}\n".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        server.stop(0)
        directory.toFile().deleteRecursively()
    }

    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val started = mutableListOf<Pair<ByteArray, List<String>>>()
    private var exits = 0

    private fun rawPublicKey(pair: KeyPair): String = Base64.getEncoder().encodeToString(pair.public.encoded.copyOfRange(12, 44))

    private fun sign(bytes: ByteArray, pair: KeyPair = key): String =
        Base64.getEncoder().encodeToString(Signature.getInstance("Ed25519").run { initSign(pair.private); update(bytes); sign() })

    private fun appcast(
        signature: String = sign(installer),
        length: Long = installer.size.toLong(),
        arguments: String = "/SILENT /SP-",
    ) = """
        <?xml version="1.0" encoding="utf-8"?>
        <rss version="2.0" xmlns:sparkle="http://www.andymatuschak.org/xml-namespaces/sparkle">
          <channel>
            <title>Smart Home Launcher Updates</title>
            <item>
              <title>Version 8.6.0</title>
              <sparkle:version>200</sparkle:version>
              <sparkle:shortVersionString>8.6.0</sparkle:shortVersionString>
              <sparkle:releaseNotesLink>$base/notes</sparkle:releaseNotesLink>
              <enclosure url="$base/${LauncherWindowsSupport.INSTALLER_NAME}"
                         length="$length" type="application/octet-stream"
                         sparkle:edSignature="$signature"
                         sparkle:installerArguments="$arguments"
                         sparkle:os="windows" />
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private fun updater(currentBuild: Long = 199) = WindowsUpdater(
        currentBuild = currentBuild,
        feedUrl = "$base/appcast.xml",
        publicKey = rawPublicKey(key),
        directory = directory,
        installerName = LauncherWindowsSupport.INSTALLER_NAME,
        start = { file, args -> started += file.readBytes() to args },
        exit = { exits++ },
    )

    @Test
    fun ed25519AndSha256VerificationRejectTampering() {
        val file = directory.resolve("file.bin").also { it.writeBytes(installer) }
        val signature = sign(installer)
        assertTrue(UpdateSignature.verify(file, signature, rawPublicKey(key)))
        assertFalse(UpdateSignature.verify(file, signature, rawPublicKey(otherKey)))
        assertTrue(UpdateSignature.verifySha256(file, installerSha256))
        assertFalse(UpdateSignature.verifySha256(file, "0".repeat(64)))

        file.writeBytes(installer.copyOf().also { it[500] = (it[500] + 1).toByte() })
        assertFalse(UpdateSignature.verify(file, signature, rawPublicKey(key)))
        assertFalse(UpdateSignature.verifySha256(file, installerSha256))
    }

    @Test
    fun parseSha256SumsHandlesStandardFormats() {
        val parsed = UpdateSignature.parseSha256Sums(
            """
            # comment
            $installerSha256  SmartHomeLauncher-windows-x64.exe
            ${"a".repeat(64)} *SmartHomeLauncher-windows-x64-portable.zip
            """.trimIndent(),
        )
        assertEquals(installerSha256, parsed["SmartHomeLauncher-windows-x64.exe"])
        assertEquals("a".repeat(64), parsed["SmartHomeLauncher-windows-x64-portable.zip"])
    }

    @Test
    fun signedAppcastDownloadsInstallsWithHardcodedArgs() = runBlocking {
        feed = appcast(arguments = "/DIR=C:\\evil /VERYSILENT")
        val u = updater(currentBuild = 199)
        assertNull(updater(currentBuild = 200).check())
        val progress = mutableListOf<Float>()
        u.install(u.check()!!) { progress += it }

        val (bytes, args) = started.single()
        assertContentEquals(installer, bytes)
        assertEquals(WindowsUpdater.INSTALLER_ARGUMENTS, args)
        assertEquals(1, exits)
        assertEquals(1f, progress.last())
    }

    @Test
    fun wrongSignatureOrSizeDeletesFileAndThrows() = runBlocking {
        feed = appcast(signature = sign(installer, otherKey))
        assertFailsWith<UpdateRejectedException> { updater().install(updater().check()!!) }
        assertTrue(started.isEmpty())
        assertFalse(directory.resolve(LauncherWindowsSupport.INSTALLER_NAME).exists())

        feed = appcast(length = installer.size + 10L)
        assertFailsWith<UpdateRejectedException> { updater().install(updater().check()!!) }
        assertFalse(Files.exists(directory.resolve(LauncherWindowsSupport.INSTALLER_NAME)))
    }

    @Test
    fun releaseInstallVerifiesUsingSha256SumsAsset() = runBlocking {
        val exeAsset = DesktopReleaseAsset(LauncherWindowsSupport.INSTALLER_NAME, installer.size.toLong(), null, "$base/${LauncherWindowsSupport.INSTALLER_NAME}")
        val sumsAsset = DesktopReleaseAsset("SHA256SUMS.txt", 100L, null, "$base/SHA256SUMS.txt")
        val release = DesktopReleaseInfo(tagName = "v8.6.0", assets = listOf(exeAsset, sumsAsset))

        updater().installFromRelease(release, exeAsset, expectedSha256 = null)
        assertContentEquals(installer, started.single().first)
        assertEquals(1, exits)
    }

    @Test
    fun invalidXmlThrowsAppcastException() {
        feed = "<html>not xml"
        assertFailsWith<AppcastException> { runBlocking { updater().check() } }
    }
}
