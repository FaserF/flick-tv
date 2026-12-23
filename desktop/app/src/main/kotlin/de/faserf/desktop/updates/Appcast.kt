package de.faserf.desktop.updates

import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** Update item offered to the desktop user from an Appcast or GitHub Release. */
interface DesktopUpdate {
    val version: String
    val notesUrl: String?
}

/** One release item from a Sparkle-compatible RSS 2.0 Appcast feed. */
data class AppcastItem(
    val build: Long,
    override val version: String,
    override val notesUrl: String?,
    val installer: AppcastEnclosure,
) : DesktopUpdate

data class AppcastEnclosure(
    val url: String,
    val length: Long,
    val signature: String,
)

class AppcastException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Hardened XML parser for Sparkle-compatible update feeds (DTDs and external entities disabled).
 * Any `sparkle:installerArguments` value is ignored because the feed XML itself is unsigned.
 */
object Appcast {
    const val SPARKLE_NAMESPACE = "http://www.andymatuschak.org/xml-namespaces/sparkle"

    fun parse(xml: String, os: String): List<AppcastItem> {
        val document = try {
            builderFactory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: SAXException) {
            throw AppcastException("The update feed is not valid XML", e)
        }
        val items = document.getElementsByTagName("item")
        return (0 until items.length)
            .mapNotNull { parseItem(items.item(it) as Element, os) }
            .sortedByDescending { it.build }
    }

    private fun parseItem(item: Element, os: String): AppcastItem? {
        val enclosure = item.children("enclosure")
            .firstOrNull { it.getAttributeNS(SPARKLE_NAMESPACE, "os") == os } ?: return null
        val buildText = item.sparkleText("version")
        return AppcastItem(
            build = buildText.toLongOrNull() ?: throw AppcastException("The build number '$buildText' is not numeric"),
            version = item.sparkleText("shortVersionString"),
            notesUrl = item.sparkleChildren("releaseNotesLink").firstOrNull()?.textContent?.trim()?.takeIf(String::isNotEmpty),
            installer = AppcastEnclosure(
                url = enclosure.required("url", null),
                length = enclosure.required("length", null).toLongOrNull()?.takeIf { it > 0 }
                    ?: throw AppcastException("The installer length must be positive"),
                signature = enclosure.required("edSignature", SPARKLE_NAMESPACE),
            ),
        )
    }

    private fun Element.children(name: String): List<Element> =
        (0 until childNodes.length).map(childNodes::item).filterIsInstance<Element>()
            .filter { it.namespaceURI == null && it.localName == name }

    private fun Element.sparkleChildren(name: String): List<Element> =
        (0 until childNodes.length).map(childNodes::item).filterIsInstance<Element>()
            .filter { it.namespaceURI == SPARKLE_NAMESPACE && it.localName == name }

    private fun Element.sparkleText(name: String): String =
        sparkleChildren(name).firstOrNull()?.textContent?.trim()?.takeIf(String::isNotEmpty)
            ?: throw AppcastException("An item has no sparkle:$name")

    private fun Element.required(name: String, namespace: String?): String =
        (if (namespace == null) getAttribute(name) else getAttributeNS(namespace, name))
            .takeIf(String::isNotEmpty) ?: throw AppcastException("An enclosure has no $name")

    private val builderFactory: DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        isExpandEntityReferences = false
    }
}
