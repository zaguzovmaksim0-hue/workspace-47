package dev.junta.firmamobile.ui.expat

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal enum class PortalLabel(val key: String) {
    TITLE("title"), DESCRIPTION("description"), LANGUAGE("language"), SEARCH("search"), CLEAR("clear"),
    BROWSE("browse"), NO_MATCHES("noMatches"), SCAN("scan"), PRIVACY("privacy"), PAGE_TITLE("pageTitle"),
    SCAN_BUSY("scanBusy"), NO_VISIBLE_MATCHES("noVisibleMatches"), SCAN_UNAVAILABLE("scanUnavailable"),
    CLOSE("close"), SENSITIVE("sensitive"),
    HELP("help"), WHICH_PROBLEM("whichProblem"), ANOTHER_PROBLEM("anotherProblem"), ACCESS("access"),
    ACCESS_CHECK("accessCheck"), ACCESS_DATA("accessData"), POPUP("popup"), POPUP_CHECK("popupCheck"),
    POPUP_SAFE("popupSafe"), MOBILE("mobile"), MOBILE_CHECK("mobileCheck"), MOBILE_SAFE("mobileSafe"),
    SIGNED("signed"), SIGNED_CHECK("signedCheck"), SIGNED_JOURNAL("signedJournal"),
    CERTIFICATE("certificate"), CERTIFICATE_CHECK("certificateCheck"), CERTIFICATE_SAFE("certificateSafe"),
    SECURITY_STOP("securityStop"), SECURITY_VERIFY("securityVerify"), PICKER_UNAVAILABLE("pickerUnavailable"),
}

/** A single trusted APK asset, never a network response or page content. No URL is retained. */
internal class ExpatGlossary private constructor(
    val entries: List<GlossaryEntry>,
    private val labels: Map<PortalLabel, Map<String, String>>,
) {
    private val index = GlossaryIndex(entries)
    val dictionary: Map<String, Int> get() = index.exact

    fun label(key: PortalLabel, language: String): String {
        val values = labels.getValue(key)
        return values[language] ?: values.getValue("es")
    }

    fun match(label: String): Int? = glossaryKey(label)?.let(dictionary::get)
    fun search(query: String): List<GlossaryEntry> = index.search(query)

    companion object {
        fun read(stream: InputStream): ExpatGlossary? = try {
            val data = stream.use(::readBundledAsset)
            val tokens = JSONTokener(data)
            val root = requireNotNull(tokens.nextValue() as? JSONObject)
            require(tokens.nextClean() == '\u0000' && root.get("schema") == 1)
            val terms = root.getJSONArray("terms")
            val sources = root.getJSONObject("sources")
            require(terms.length() == TERM_COUNT)
            val entries = List(TERM_COUNT) { i -> readEntry(terms.getJSONObject(i), i + 1, sources) }
            ExpatGlossary(entries, readLabels(root.getJSONObject("labels")))
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

private const val TERM_COUNT = 250
private const val MAX_ASSET_BYTES = 230_400
private const val MAX_ALIASES = 6
private const val MAX_EXPLANATION = 195
private const val MAX_TRANSLATION = 260
private val baseLanguages = listOf("es", "en", "ca", "eu", "gl")

private fun readBundledAsset(input: InputStream): String {
    val bytes = ByteArray(MAX_ASSET_BYTES + 1)
    var size = 0
    while (size <= MAX_ASSET_BYTES) {
        val count = input.read(bytes, size, bytes.size - size)
        if (count < 0) break
        require(count > 0)
        size += count
    }
    require(size <= MAX_ASSET_BYTES)
    return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size)).toString()
}

private fun checkedText(raw: Any?, max: Int): String {
    require(raw is String && raw.isNotBlank() && raw.length <= max && raw == raw.trim())
    require(raw.none { it.isISOControl() || it == '<' || it == '>' })
    return raw
}

private fun readAliases(array: JSONArray): List<String> {
    require(array.length() <= MAX_ALIASES)
    return List(array.length()) { checkedText(array.get(it), MAX_GLOSSARY_LABEL) }
}

private fun readEntry(term: JSONObject, id: Int, sources: JSONObject): GlossaryEntry {
    require(term.get("id") == id)
    val source = checkedText(term.get("source"), MAX_GLOSSARY_LABEL)
    require((sources.get(source) as? String)?.startsWith("https://") == true)
    return GlossaryEntry(
        id = id,
        spanish = checkedText(term.get("es"), MAX_GLOSSARY_LABEL),
        aliases = readAliases(term.getJSONArray("alias")),
        explanations = GlossaryLanguage.entries.associateWith {
            checkedText(term.get(it.code), MAX_EXPLANATION)
        },
    )
}

private fun readLabels(data: JSONObject) = PortalLabel.entries.associateWith { label ->
    val values = data.getJSONObject(label.key)
    baseLanguages.associateWith { checkedText(values.get(it), MAX_TRANSLATION) }
}
