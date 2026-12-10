package dev.junta.firmamobile.browser.download

import java.text.Normalizer
import java.util.Locale

/** Advisory filename only; never a filesystem path or a promise about the bytes' actual type. */
internal object DownloadFileName {
    private const val MAX_NAME_BYTES = 180
    private const val INPUT_PREFIX = 4096
    private const val INPUT_TAIL = 64
    private const val FALLBACK = "documento.bin"
    private const val SAFE_SUFFIX = ".bin"
    private val DEVICE = Regex("CON|PRN|AUX|NUL|CONIN[$]|CONOUT[$]|CLOCK[$]|COM[1-9]|LPT[1-9]", RegexOption.IGNORE_CASE)
    private val EXT = Regex("[A-Za-z0-9]{1,10}")
    private val activeExtensions = setOf(
        "apk", "apks", "xapk", "apkm", "aab", "dex", "exe", "msi", "msix", "msixbundle", "msp", "com",
        "bat", "cmd", "scr", "pif", "lnk", "url", "js", "mjs", "cjs", "jse", "vbs", "vbe", "wsf", "hta",
        "ps1", "reg", "sh", "bash", "jar", "appimage", "desktop", "dmg", "pkg", "ipa", "elf", "so",
        "psm1", "dll", "sys", "cpl", "wsh", "sct", "app", "command", "html", "htm", "xhtml", "xht",
        "shtml", "mhtml", "mht", "svg", "svgz", "chm",
    )
    private val ignoredTypes = setOf(
        Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
        Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
    )

    fun fromContentDisposition(header: String?): String? = ContentDispositionFileName.parse(header)?.let(::safe)

    fun safe(suggested: String?): String {
        val raw = suggested.orEmpty()
        // Bound normalization, but retain the real tail: truncating the input prefix first
        // loses the suffix of valid long receipts and can change the apparent file type.
        val bounded = boundedSource(raw)
        val filtered = buildString {
            bounded.codePoints().forEach { point ->
                when {
                    Character.isISOControl(point) || Character.getType(point) in ignoredTypes -> Unit
                    point < ASCII_LIMIT && point.toChar() in "/\\:*?\"<>|" -> append('_')
                    else -> appendCodePoint(point)
                }
            }
        }
        // Removing controls may bring a base letter back next to its combining accent.
        val cleaned = Normalizer.normalize(filtered, Normalizer.Form.NFC).trim { it.isWhitespace() || it == '.' }
        if (cleaned.isEmpty()) return FALLBACK
        val guarded = guardComponents(cleaned)
        val extension = guarded.substringAfterLast('.', "").takeIf { EXT.matches(it) }?.let { ".$it" }.orEmpty()
        val result = fit(guarded.dropLast(extension.length), extension)
        // Check the final name too: a byte cutoff in a long extensionless stem can itself expose ".exe".
        val neutral = if (dangerousSuffix(result.substringAfterLast('.', ""))) {
            fit(guardComponents(result).removeSuffix(SAFE_SUFFIX), SAFE_SUFFIX)
        } else result
        return neutral.takeIf(::safeComponents) ?: FALLBACK
    }

    private fun guardComponents(name: String): String {
        val parts = name.split('.')
        val guarded = parts.mapIndexed { index, part ->
            val component = part.trimEnd { it.isWhitespace() || it == '.' }
            when {
                reservedComponent(component) -> "_$component"
                index > 0 && dangerousSuffix(component) -> "_$component"
                else -> component
            }
        }.joinToString(".")
        return if (parts.size > 1 && dangerousSuffix(parts.last())) guarded + SAFE_SUFFIX else guarded
    }

    private fun safeComponents(name: String): Boolean = name.split('.').withIndex().all { (index, part) ->
        !reservedComponent(part) && (index == 0 || !dangerousSuffix(part))
    }

    private fun reservedComponent(value: String): Boolean =
        DEVICE.matches(Normalizer.normalize(value, Normalizer.Form.NFKC).trim())

    internal fun dangerousSuffix(value: String): Boolean =
        Normalizer.normalize(value, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT) in activeExtensions

    private fun boundedSource(raw: String): String {
        if (raw.length <= INPUT_PREFIX + INPUT_TAIL) return raw
        var end = raw.length
        while (end > 0) {
            val point = raw.codePointBefore(end)
            if (!ignoredAtEnd(point)) break
            end -= Character.charCount(point)
        }
        return if (end <= INPUT_PREFIX + INPUT_TAIL) raw.substring(0, end)
            else raw.take(INPUT_PREFIX) + "_" + raw.substring(end - INPUT_TAIL, end)
    }

    private fun ignoredAtEnd(point: Int): Boolean = point == '.'.code || Character.isWhitespace(point) ||
        Character.isSpaceChar(point) || Character.isISOControl(point) || Character.getType(point) in ignoredTypes

    private fun fit(stem: String, extension: String): String {
        val room = MAX_NAME_BYTES - extension.length // validated ASCII suffix
        val name = buildString {
            var bytes = 0
            val iterator = stem.codePoints().iterator()
            while (iterator.hasNext()) {
                val point = iterator.nextInt()
                val size = String(Character.toChars(point)).toByteArray(Charsets.UTF_8).size
                if (bytes + size > room) break
                appendCodePoint(point)
                bytes += size
            }
        }.trimEnd { it.isWhitespace() || it == '.' }
        return if (name.isEmpty()) FALLBACK else name + extension
    }

    private const val ASCII_LIMIT = 128
}
