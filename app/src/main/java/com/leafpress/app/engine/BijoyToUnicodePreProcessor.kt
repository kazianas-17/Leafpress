package com.leafpress.app.engine

import android.content.Context
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * Pure-JDK OOXML (.docx) pre-processor that detects legacy Bijoy / SutonnyMJ ANSI Bangla font
 * runs, converts their text to canonical Unicode Bangla (including juktakkhor conjuncts,
 * visual-to-logical kar/ref reordering, and split vowel combination), and rewrites those fonts
 * to "Noto Sans Bengali" so WordCraft renders Bangladeshi Word documents cleanly.
 *
 * Non-Bijoy runs (e.g., English) and runs already containing Unicode Bangla (U+0980..U+09FF)
 * are left completely untouched. All other ZIP entries (images, relationships, themes,
 * numbering) are copied byte-for-byte unchanged.
 */
object BijoyToUnicodePreProcessor {

    private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"
    private const val TARGET_UNICODE_FONT = "Noto Sans Bengali"
    private const val REF_SENTINEL = '\uE000'
    private const val MAX_XML_ENTRY_BYTES = 20L * 1024L * 1024L

    private val BIJOY_FONT_MARKERS = listOf(
        "sutonny",
        "bijoy",
        "sulekha",
        "tonnybangla",
        "boishakhi",
        "bangsee",
        "bongshai"
    )

    private val TARGET_DOCUMENT_XML_REGEX = Regex(
        pattern = "^word/(document|header\\d*|footer\\d*|footnotes|endnotes)\\.xml$",
        option = RegexOption.IGNORE_CASE
    )

    /**
     * Multi-character or single-character Bijoy ANSI -> Unicode Bangla substitutions.
     * Checked before falling back to raw character emission.
     */
    private val MULTI_CHAR_MAP: Map<String, String> = mapOf(
        "Av" to "আ"
    )

    private val CHAR_MAP: Map<Char, String> = buildMap {
        // Independent vowels
        put('A', "অ")
        put('B', "ই")
        put('C', "ঈ")
        put('D', "উ")
        put('E', "ঊ")
        put('F', "ঋ")
        put('G', "এ")
        put('H', "ঐ")
        put('I', "ও")
        put('J', "ঔ")

        // Consonants
        put('K', "ক")
        put('L', "খ")
        put('M', "গ")
        put('N', "ঘ")
        put('O', "ঙ")
        put('P', "চ")
        put('Q', "ছ")
        put('R', "জ")
        put('S', "ঝ")
        put('T', "ঞ")
        put('U', "ট")
        put('V', "ঠ")
        put('W', "ড")
        put('X', "ঢ")
        put('Y', "ণ")
        put('Z', "ত")
        put('_', "থ")
        put('`', "দ")
        put('a', "ধ")
        put('b', "ন")
        put('c', "প")
        put('d', "ফ")
        put('e', "ব")
        put('f', "ভ")
        put('g', "ম")
        put('h', "য")
        put('i', "র")
        put('j', "ল")
        put('k', "শ")
        put('l', "ষ")
        put('m', "স")
        put('n', "হ")
        put('o', "ড়")
        put('p', "ঢ়")
        put('q', "য়")
        put('r', "ৎ")
        put('s', "ং")
        put('t', "ঃ")
        put('u', "ঁ")

        // Digits & punctuation
        put('0', "০")
        put('1', "১")
        put('2', "২")
        put('3', "৩")
        put('4', "৪")
        put('5', "৫")
        put('6', "৬")
        put('7', "৭")
        put('8', "৮")
        put('9', "৯")
        put('|', "।")

        // Vowel signs (kars), phalas, hasanta, ref
        put('v', "া")
        put('w', "ি")
        put('x', "ী")
        put('y', "ু")
        put('z', "ূ")
        put('~', "ূ")
        put('\u0192', "ূ") // ƒ
        put('\u201E', "ৃ") // „
        put('\u2026', "ৃ") // …
        put('\u2020', "ে") // †
        put('\u2021', "ে") // ‡
        put('\u02C6', "ৈ") // ˆ
        put('\u2030', "ৈ") // ‰
        put('\u0160', "ৗ") // Š (au length mark; combines with ে -> ৌ)
        put('&', "্")
        put('\u00A8', "্য") // ¨ ja-phala
        put('\u00AB', "্র") // « ra-phala
        put('\u00A9', REF_SENTINEL.toString()) // © ref (reordered before cluster)

        // Common Bijoy juktakkhor (conjunct) glyphs
        put('\u00FF', "ক্ষ") // ÿ
        put('\u00C1', "জ্ঞ") // Á
        put('\u00C2', "ত্র") // Â
        put('\u00CE', "ত্র") // Î
        put('\u00B0', "ঙ্গ") // °
        put('\u00BD', "ঙ্গ") // ½
        put('\u00BC', "ঙ্ক") // ¼
        put('\u00BE', "জ্জ") // ¾
        put('\u00C0', "ঞ্চ") // À
        put('\u00C3', "ত্ত") // Ã
        put('\u00C4', "ত্থ") // Ä
        put('\u00C5', "ত্ন") // Å
        put('\u00C6', "ত্ম") // Æ
        put('\u00C7', "ত্ব") // Ç
        put('\u00C8', "দ্দ") // È
        put('\u00C9', "দ্ধ") // É
        put('\u00CA', "দ্ব") // Ê
        put('\u00CB', "দ্ম") // Ë
        put('\u00CC', "ন্ত") // Ì
        put('\u00CD', "ন্ধ") // Í
        put('\u00CF', "ন্ন") // Ï
        put('\u00D0', "প্ট") // Ð
        put('\u00D1', "প্ত") // Ñ
        put('\u00D2', "প্ন") // Ò
        put('\u00D3', "প্প") // Ó
        put('\u00D4', "প্স") // Ô
        put('\u00D5', "ব্দ") // Õ
        put('\u00D6', "ব্ধ") // Ö
        put('\u00D7', "ব্ব") // ×
        put('\u00D8', "ব্ল") // Ø
        put('\u00D9', "ম্ন") // Ù
        put('\u00DA', "ম্প") // Ú
        put('\u00DB', "ম্ব") // Û
        put('\u00DC', "ম্ভ") // Ü
        put('\u00DD', "ম্ম") // Ý
        put('\u00DE', "ম্ল") // Þ
        put('\u00DF', "ল্ক") // ß
        put('\u00E0', "ল্গ") // à
        put('\u00E1', "ল্ট") // á
        put('\u00E2', "ল্ড") // â
        put('\u00E3', "ল্প") // ã
        put('\u00E4', "ল্ল") // ä
        put('\u00E5', "শ্চ") // å
        put('\u00E6', "শ্ন") // æ
        put('\u00E7', "শ্ব") // ç
        put('\u00E8', "শ্ম") // è
        put('\u00E9', "শ্ল") // é
        put('\u00EA', "ষ্ক") // ê
        put('\u00EB', "ষ্ট") // ë
        put('\u00EC', "ষ্ঠ") // ì
        put('\u00ED', "ষ্ণ") // í
        put('\u00EE', "ষ্প") // î
        put('\u00EF', "ষ্ফ") // ï
        put('\u00F0', "ষ্ম") // ð
        put('\u00F1', "স্ক") // ñ
        put('\u00F2', "স্ট") // ò
        put('\u00F3', "স্ত") // ó
        put('\u00F4', "স্থ") // ô
        put('\u00F5', "স্ন") // õ
        put('\u00F6', "স্প") // ö
        put('\u00F7', "স্ফ") // ÷
        put('\u00F8', "স্ব") // ø
        put('\u00F9', "স্ম") // ù
        put('\u00FA', "স্ল") // ú
        put('\u00FB', "হু")  // û
        put('\u00FC', "হৃ")  // ü
        put('\u00FD', "হ্ন") // ý
        put('\u00FE', "হ্ম") // þ
    }

    private data class StyleFontInfo(
        val styleId: String,
        val basedOn: String?,
        val directFont: String?,
        val styleElement: Element
    )

    private class StylesAnalysis(
        val docDefaultFont: String?,
        val effectiveFonts: Map<String, String?>,
        val hasAnyBijoyStyleOrDefault: Boolean
    ) {
        fun isBijoyStyle(styleId: String?): Boolean {
            if (styleId.isNullOrBlank()) return false
            return isBijoyFont(effectiveFonts[styleId])
        }

        val isDocDefaultBijoy: Boolean
            get() = isBijoyFont(docDefaultFont)
    }

    /**
     * Checks whether the given `.docx` file contains legacy Bijoy ANSI Bangla fonts.
     * If so, returns a temporary preprocessed `.docx` with Bijoy runs converted to Unicode Bangla
     * and font attributes rewritten to `"Noto Sans Bengali"`.
     * If no Bijoy fonts are found (or none require conversion), returns [inputDocx] unchanged.
     */
    fun preprocessIfNeeded(context: Context, inputDocx: File): File {
        val tempDir = File(context.cacheDir, "word_tmp").apply { mkdirs() }
        return preprocessIfNeeded(inputDocx, tempDir)
    }

    internal fun preprocessIfNeeded(inputDocx: File, tempDir: File): File {
        if (!inputDocx.exists() || inputDocx.length() == 0L) return inputDocx
        tempDir.mkdirs()

        val updatedXmlEntries = LinkedHashMap<String, ByteArray>()
        var foundAnyBijoy = false

        runCatching {
            ZipFile(inputDocx).use { zip ->
                val stylesEntry = zip.getEntry("word/styles.xml")
                var stylesDoc: Document? = null
                var stylesAnalysis = StylesAnalysis(null, emptyMap(), false)

                if (stylesEntry != null && stylesEntry.size <= MAX_XML_ENTRY_BYTES) {
                    val stylesBytes = zip.getInputStream(stylesEntry).use { it.readBytes() }
                    stylesDoc = parseXmlSafely(stylesBytes)
                    if (stylesDoc != null) {
                        stylesAnalysis = analyzeStyles(stylesDoc)
                        if (stylesAnalysis.hasAnyBijoyStyleOrDefault) {
                            foundAnyBijoy = true
                        }
                    }
                }

                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (!TARGET_DOCUMENT_XML_REGEX.matches(name)) continue
                    if (entry.size > MAX_XML_ENTRY_BYTES) continue

                    val rawBytes = zip.getInputStream(entry).use { it.readBytes() }
                    val doc = parseXmlSafely(rawBytes) ?: continue
                    val modified = processDocumentXml(doc, stylesAnalysis)
                    if (modified) {
                        foundAnyBijoy = true
                        updatedXmlEntries[name] = serializeXml(doc)
                    }
                }

                // Rewrite matching Bijoy font references in word/styles.xml if any Bijoy usage exists
                if (foundAnyBijoy && stylesDoc != null && stylesAnalysis.hasAnyBijoyStyleOrDefault) {
                    val stylesModified = rewriteBijoyFontsInStyles(stylesDoc)
                    if (stylesModified) {
                        updatedXmlEntries["word/styles.xml"] = serializeXml(stylesDoc)
                    }
                }
            }
        }.onFailure {
            return inputDocx
        }

        if (!foundAnyBijoy || updatedXmlEntries.isEmpty()) {
            return inputDocx
        }

        val outFile = File.createTempFile("bijoy_unicode_", ".docx", tempDir)
        return try {
            ZipFile(inputDocx).use { sourceZip ->
                ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                    val writtenNames = HashSet<String>()
                    val entries = sourceZip.entries()
                    while (entries.hasMoreElements()) {
                        val srcEntry = entries.nextElement()
                        if (!writtenNames.add(srcEntry.name)) continue

                        val replacement = updatedXmlEntries[srcEntry.name]
                        if (replacement != null) {
                            val newEntry = ZipEntry(srcEntry.name)
                            zos.putNextEntry(newEntry)
                            zos.write(replacement)
                            zos.closeEntry()
                        } else if (srcEntry.isDirectory) {
                            val dirEntry = ZipEntry(srcEntry.name)
                            zos.putNextEntry(dirEntry)
                            zos.closeEntry()
                        } else {
                            val copyEntry = ZipEntry(srcEntry.name)
                            zos.putNextEntry(copyEntry)
                            sourceZip.getInputStream(srcEntry).use { input ->
                                input.copyTo(zos)
                            }
                            zos.closeEntry()
                        }
                    }
                }
            }
            outFile
        } catch (_: Exception) {
            outFile.delete()
            inputDocx
        }
    }

    fun isBijoyFont(fontName: String?): Boolean {
        if (fontName.isNullOrBlank()) return false
        val lower = fontName.lowercase(Locale.US)
        return BIJOY_FONT_MARKERS.any { lower.contains(it) }
    }

    fun containsUnicodeBangla(text: String): Boolean {
        for (ch in text) {
            if (ch in '\u0980'..'\u09FF') return true
        }
        return false
    }

    /**
     * Converts a legacy Bijoy / SutonnyMJ ANSI encoded string into canonical Unicode Bangla.
     * Leaves strings already containing Unicode Bangla characters completely untouched.
     */
    fun convertBijoyToUnicode(input: String): String {
        if (input.isEmpty() || containsUnicodeBangla(input)) return input

        // Step 0: Substitute multi-char and single-char Bijoy glyphs
        val sb = StringBuilder(input.length * 2)
        var i = 0
        while (i < input.length) {
            var matchedMulti = false
            for ((src, dst) in MULTI_CHAR_MAP) {
                if (input.startsWith(src, i)) {
                    sb.append(dst)
                    i += src.length
                    matchedMulti = true
                    break
                }
            }
            if (matchedMulti) continue

            val ch = input[i]
            val mapped = CHAR_MAP[ch]
            if (mapped != null) {
                sb.append(mapped)
            } else {
                sb.append(ch)
            }
            i++
        }

        // Step 1: Move pre-base kar signs (ি, ে, ৈ) placed before C(্C)* to after that cluster
        val afterPreBase = reorderPreBaseKars(sb.toString())

        // Step 2: Combine split vowel signs (ে + া -> ো, ে + ৗ -> ৌ)
        val afterSplitVowels = afterPreBase
            .replace("\u09C7\u09BE", "\u09CB")
            .replace("\u09C7\u09D7", "\u09CC")

        // Step 3: Move post-base ref (© sentinel -> র্) placed after a cluster to before that cluster
        val afterRef = reorderRefSentinel(afterSplitVowels)

        // Step 4: Normalize ordering around chandrabindu, anusvara, visarga, and nukta
        return normalizeCombiningOrder(afterRef)
    }

    private fun reorderPreBaseKars(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        val len = text.length
        while (i < len) {
            val ch = text[i]
            if (isPreBaseKar(ch) && i + 1 < len && isBanglaConsonant(text[i + 1])) {
                val clusterStart = i + 1
                val clusterEnd = findConsonantClusterEnd(text, clusterStart)
                out.append(text, clusterStart, clusterEnd)
                out.append(ch)
                i = clusterEnd
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private fun reorderRefSentinel(text: String): String {
        val chars = StringBuilder(text)
        var i = 0
        while (i < chars.length) {
            if (chars[i] != REF_SENTINEL) {
                i++
                continue
            }

            // Walk backward over any trailing combining vowel signs/nukta/nasals attached to the target cluster
            var cursor = i - 1
            while (cursor >= 0 && isClusterTrailingMark(chars[cursor])) {
                cursor--
            }

            // Walk backward over consonant conjunct chain C(্C)*
            if (cursor >= 0 && isBanglaConsonant(chars[cursor])) {
                var clusterStart = cursor
                while (clusterStart - 2 >= 0 &&
                    chars[clusterStart - 1] == '\u09CD' &&
                    isBanglaConsonant(chars[clusterStart - 2])
                ) {
                    clusterStart -= 2
                }
                // Handle consonant with nukta inside conjunct chain (e.g., ড়্গ)
                while (clusterStart - 3 >= 0 &&
                    chars[clusterStart - 1] == '\u09CD' &&
                    chars[clusterStart - 2] == '\u09BC' &&
                    isBanglaConsonant(chars[clusterStart - 3])
                ) {
                    clusterStart -= 3
                }

                chars.deleteCharAt(i)
                chars.insert(clusterStart, "\u09B0\u09CD")
                i += 1 // shifted right by inserting 2 chars and deleting 1
            } else {
                // Standalone fallback if no preceding consonant cluster exists
                chars.replace(i, i + 1, "\u09B0\u09CD")
                i += 2
            }
        }
        return chars.toString()
    }

    private fun normalizeCombiningOrder(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            // Ensure chandrabindu/anusvara/visarga (ঁ/ং/ঃ) follow vowel signs (া..ৌ, ৗ)
            if (isPostVowelModifier(ch) && i + 1 < text.length && isBanglaVowelSign(text[i + 1])) {
                out.append(text[i + 1])
                out.append(ch)
                i += 2
            } else if (ch == '\u09BC' && i > 0 && isBanglaVowelSign(text[i - 1])) {
                // If nukta landed directly after a vowel sign, place it before the vowel sign on the consonant
                val prevVowel = out[out.length - 1]
                out.setCharAt(out.length - 1, ch)
                out.append(prevVowel)
                i++
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    /**
     * Finds the exclusive end index of a Bangla consonant cluster `C(়)?(্ C(়)?)*`
     * starting at [startIndex] (where `text[startIndex]` is assumed to be a consonant).
     */
    private fun findConsonantClusterEnd(text: String, startIndex: Int): Int {
        var idx = startIndex + 1
        val len = text.length
        if (idx < len && text[idx] == '\u09BC') idx++ // nukta
        while (idx < len && text[idx] == '\u09CD') {
            if (idx + 1 < len && isBanglaConsonant(text[idx + 1])) {
                idx += 2
                if (idx < len && text[idx] == '\u09BC') idx++ // nukta on conjunct consonant
            } else {
                break
            }
        }
        return idx
    }

    private fun isPreBaseKar(ch: Char): Boolean =
        ch == '\u09BF' || ch == '\u09C7' || ch == '\u09C8' // ি, ে, ৈ

    private fun isBanglaConsonant(ch: Char): Boolean =
        (ch in '\u0995'..'\u09B9') || ch == '\u09DC' || ch == '\u09DD' || ch == '\u09DF'

    private fun isBanglaVowelSign(ch: Char): Boolean =
        ch in '\u09BE'..'\u09CC' || ch == '\u09D7'

    private fun isPostVowelModifier(ch: Char): Boolean =
        ch == '\u0981' || ch == '\u0982' || ch == '\u0983' // ঁ, ং, ঃ

    private fun isClusterTrailingMark(ch: Char): Boolean =
        isBanglaVowelSign(ch) || ch == '\u09BC' || isPostVowelModifier(ch)

    private fun analyzeStyles(doc: Document): StylesAnalysis {
        val root = doc.documentElement ?: return StylesAnalysis(null, emptyMap(), false)

        val docDefaultsEl = firstDirectChild(root, "docDefaults")
        val rPrDefaultEl = docDefaultsEl?.let { firstDirectChild(it, "rPrDefault") }
        val defaultRPrEl = rPrDefaultEl?.let { firstDirectChild(it, "rPr") }
        val docDefaultFont = defaultRPrEl?.let { extractFontFromRPr(it) }

        val rawStyles = LinkedHashMap<String, StyleFontInfo>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && localNameOf(node) == "style") {
                val styleId = getWordAttr(node, "styleId") ?: continue
                val basedOnEl = firstDirectChild(node, "basedOn")
                val basedOn = basedOnEl?.let { getWordAttr(it, "val") }
                val rPrEl = firstDirectChild(node, "rPr")
                val directFont = rPrEl?.let { extractFontFromRPr(it) }
                rawStyles[styleId] = StyleFontInfo(styleId, basedOn, directFont, node)
            }
        }

        val resolvedFonts = LinkedHashMap<String, String?>()
        fun resolveStyleFont(styleId: String, visited: MutableSet<String>): String? {
            if (resolvedFonts.containsKey(styleId)) return resolvedFonts[styleId]
            if (!visited.add(styleId)) return docDefaultFont
            val info = rawStyles[styleId] ?: return docDefaultFont
            val font = info.directFont
                ?: info.basedOn?.let { resolveStyleFont(it, visited) }
                ?: docDefaultFont
            resolvedFonts[styleId] = font
            return font
        }

        var hasBijoy = isBijoyFont(docDefaultFont)
        for (styleId in rawStyles.keys) {
            val resolved = resolveStyleFont(styleId, HashSet())
            if (isBijoyFont(resolved)) hasBijoy = true
        }

        return StylesAnalysis(
            docDefaultFont = docDefaultFont,
            effectiveFonts = resolvedFonts,
            hasAnyBijoyStyleOrDefault = hasBijoy
        )
    }

    private fun rewriteBijoyFontsInStyles(doc: Document): Boolean {
        var modified = false
        val root = doc.documentElement ?: return false

        // Rewrite docDefaults font if Bijoy
        val docDefaultsEl = firstDirectChild(root, "docDefaults")
        val rPrDefaultEl = docDefaultsEl?.let { firstDirectChild(it, "rPrDefault") }
        val defaultRPrEl = rPrDefaultEl?.let { firstDirectChild(it, "rPr") }
        if (defaultRPrEl != null && rewriteRFontsIfBijoy(defaultRPrEl)) {
            modified = true
        }

        // Rewrite any <w:style>/<w:rPr>/<w:rFonts> referencing Bijoy fonts
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && localNameOf(node) == "style") {
                val rPrEl = firstDirectChild(node, "rPr")
                if (rPrEl != null && rewriteRFontsIfBijoy(rPrEl)) {
                    modified = true
                }
            }
        }
        return modified
    }

    private fun processDocumentXml(doc: Document, stylesAnalysis: StylesAnalysis): Boolean {
        val root = doc.documentElement ?: return false
        return walkElementForParagraphs(
            element = root,
            currentPStyleId = null,
            currentPFont = null,
            stylesAnalysis = stylesAnalysis
        )
    }

    private fun walkElementForParagraphs(
        element: Element,
        currentPStyleId: String?,
        currentPFont: String?,
        stylesAnalysis: StylesAnalysis
    ): Boolean {
        var modified = false
        val local = localNameOf(element)
        var pStyleId = currentPStyleId
        var pFont = currentPFont

        if (local == "p") {
            val pPr = firstDirectChild(element, "pPr")
            val pStyleEl = pPr?.let { firstDirectChild(it, "pStyle") }
            pStyleId = pStyleEl?.let { getWordAttr(it, "val") }
            val pRPr = pPr?.let { firstDirectChild(it, "rPr") }
            pFont = pRPr?.let { extractFontFromRPr(it) }
        }

        if (local == "r") {
            if (processRunElement(element, pStyleId, pFont, stylesAnalysis)) {
                modified = true
            }
            // Still traverse inside runs in case of nested drawing textboxes (<w:txbxContent>)
            val children = element.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child is Element && localNameOf(child) != "t" && localNameOf(child) != "rPr") {
                    if (walkElementForParagraphs(child, pStyleId, pFont, stylesAnalysis)) {
                        modified = true
                    }
                }
            }
            return modified
        }

        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                if (walkElementForParagraphs(child, pStyleId, pFont, stylesAnalysis)) {
                    modified = true
                }
            }
        }
        return modified
    }

    private fun processRunElement(
        runElement: Element,
        pStyleId: String?,
        pFont: String?,
        stylesAnalysis: StylesAnalysis
    ): Boolean {
        val rPr = firstDirectChild(runElement, "rPr")
        val runFont = rPr?.let { extractFontFromRPr(it) }
        val rStyleId = rPr?.let { firstDirectChild(it, "rStyle") }?.let { getWordAttr(it, "val") }

        val effectiveFont = runFont
            ?: rStyleId?.let { stylesAnalysis.effectiveFonts[it] }
            ?: pFont
            ?: pStyleId?.let { stylesAnalysis.effectiveFonts[it] }
            ?: stylesAnalysis.docDefaultFont

        if (!isBijoyFont(effectiveFont)) return false

        var runModified = false
        val children = runElement.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element && localNameOf(child) == "t") {
                val originalText = child.textContent ?: continue
                if (originalText.isEmpty() || containsUnicodeBangla(originalText)) continue

                val converted = convertBijoyToUnicode(originalText)
                if (converted != originalText) {
                    child.textContent = converted
                    if (converted.first().isWhitespace() || converted.last().isWhitespace()) {
                        child.setAttributeNS(XML_NS, "xml:space", "preserve")
                    }
                    runModified = true
                }
            }
        }

        if (runModified) {
            setRunFontToUnicodeBangla(runElement)
        }
        return runModified
    }

    private fun rewriteRFontsIfBijoy(rPr: Element): Boolean {
        val rFonts = firstDirectChild(rPr, "rFonts") ?: return false
        val ascii = getWordAttr(rFonts, "ascii")
        val hAnsi = getWordAttr(rFonts, "hAnsi")
        val cs = getWordAttr(rFonts, "cs")
        val eastAsia = getWordAttr(rFonts, "eastAsia")

        if (!isBijoyFont(ascii) && !isBijoyFont(hAnsi) && !isBijoyFont(cs) && !isBijoyFont(eastAsia)) {
            return false
        }
        setAllFontAttrs(rFonts, TARGET_UNICODE_FONT)
        return true
    }

    private fun setRunFontToUnicodeBangla(runElement: Element) {
        val doc = runElement.ownerDocument
        val rPr = firstDirectChild(runElement, "rPr") ?: run {
            val created = doc.createElementNS(W_NS, "w:rPr")
            runElement.insertBefore(created, runElement.firstChild)
            created
        }
        val rFonts = firstDirectChild(rPr, "rFonts") ?: run {
            val created = doc.createElementNS(W_NS, "w:rFonts")
            rPr.insertBefore(created, rPr.firstChild)
            created
        }
        setAllFontAttrs(rFonts, TARGET_UNICODE_FONT)
    }

    private fun setAllFontAttrs(rFonts: Element, fontName: String) {
        rFonts.setAttributeNS(W_NS, "w:ascii", fontName)
        rFonts.setAttributeNS(W_NS, "w:hAnsi", fontName)
        rFonts.setAttributeNS(W_NS, "w:cs", fontName)
        rFonts.setAttributeNS(W_NS, "w:eastAsia", fontName)
    }

    private fun extractFontFromRPr(rPr: Element): String? {
        val rFonts = firstDirectChild(rPr, "rFonts") ?: return null
        return getWordAttr(rFonts, "ascii")?.takeIf { it.isNotBlank() }
            ?: getWordAttr(rFonts, "hAnsi")?.takeIf { it.isNotBlank() }
            ?: getWordAttr(rFonts, "cs")?.takeIf { it.isNotBlank() }
    }

    private fun firstDirectChild(parent: Element, localName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && localNameOf(node) == localName) {
                return node
            }
        }
        return null
    }

    private fun localNameOf(node: Node): String {
        return node.localName ?: node.nodeName.substringAfter(':')
    }

    private fun getWordAttr(element: Element, localName: String): String? {
        val nsVal = element.getAttributeNS(W_NS, localName)
        if (!nsVal.isNullOrEmpty()) return nsVal
        val prefixed = element.getAttribute("w:$localName")
        if (!prefixed.isNullOrEmpty()) return prefixed
        return null
    }

    private fun parseXmlSafely(bytes: ByteArray): Document? {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isXIncludeAware = false
                isExpandEntityReferences = false
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newDocumentBuilder().parse(bytes.inputStream())
        }.getOrNull()
    }

    private fun serializeXml(doc: Document): ByteArray {
        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.INDENT, "no")
        }
        val out = ByteArrayOutputStream()
        transformer.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }
}
