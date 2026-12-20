package com.example.data.pptx

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.leafpress.app.engine.BijoyToUnicodePreProcessor
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max

sealed interface PptxLinkTarget {
    data class External(val url: String) : PptxLinkTarget
    data class Slide(val slideIndex: Int) : PptxLinkTarget
}

data class PptxTextRun(
    val text: String,
    val fontSizeSp: Float = 16f,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val colorArgb: Long? = null,
    val link: PptxLinkTarget? = null
)

enum class PptxAlign {
    START, CENTER, END, JUSTIFY
}

data class PptxParagraph(
    val runs: List<PptxTextRun>,
    val alignment: PptxAlign = PptxAlign.START,
    val bulletPrefix: String = ""
)

sealed interface PptxSlideElement {
    val x: Float
    val y: Float
    val width: Float
    val height: Float

    data class TextShape(
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        val paragraphs: List<PptxParagraph>,
        val fillColorArgb: Long? = null,
        val shapeLink: PptxLinkTarget? = null
    ) : PptxSlideElement

    data class ImageElement(
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        val bitmap: Bitmap?,
        val contentDescription: String = "Slide image",
        val link: PptxLinkTarget? = null
    ) : PptxSlideElement

    data class TableElement(
        override val x: Float,
        override val y: Float,
        override val width: Float,
        override val height: Float,
        val rows: List<List<PptxTableCell>>
    ) : PptxSlideElement
}

data class PptxTableCell(
    val text: String,
    val fillColorArgb: Long? = null,
    val link: PptxLinkTarget? = null
)

data class PptxSlide(
    val index: Int,
    val backgroundColorArgb: Long? = null,
    val elements: List<PptxSlideElement>,
    val allLinks: List<Pair<String, PptxLinkTarget>> = emptyList()
)

data class PptxPresentation(
    val aspectRatio: Float,
    val slides: List<PptxSlide>
)

private data class PptxRelEntry(
    val id: String,
    val type: String,
    val target: String,
    val isExternal: Boolean
)

/**
 * Pure-JDK OOXML `.pptx` slide deck parser using [ZipFile] and namespace-aware XML DOM parsing.
 * Applies [BijoyToUnicodePreProcessor] to legacy Bijoy/SutonnyMJ ANSI Bangla font runs,
 * safely downsamples embedded images to max 1280px, and extracts both external and internal slide links.
 */
object PptxSlideParser {

    private const val DEFAULT_CX = 12_192_000f // 16:9 standard widescreen EMU
    private const val DEFAULT_CY = 6_858_000f
    private const val MAX_IMAGE_DIM_PX = 1280
    private const val MAX_MEDIA_BYTES = 16L * 1024L * 1024L

    fun parsePptx(
        file: File,
        imageDecoder: (ByteArray) -> Bitmap? = ::decodeSampledBitmap
    ): Result<PptxPresentation> = runCatching {
        if (!file.exists() || file.length() == 0L) {
            throw IllegalArgumentException("Presentation file not found.")
        }

        ZipFile(file).use { zip ->
            val presEntry = zip.getEntry("ppt/presentation.xml")
                ?: throw IllegalArgumentException("Invalid PPTX archive: missing ppt/presentation.xml")
            val presDoc = zip.getInputStream(presEntry).use(::parseXml)

            val presRels = parseRels(zip, "ppt/_rels/presentation.xml.rels")

            val sldSz = firstDescendant(presDoc.documentElement, "sldSz")
            val slideCx = sldSz?.getAttribute("cx")?.toFloatOrNull()?.takeIf { it > 0f } ?: DEFAULT_CX
            val slideCy = sldSz?.getAttribute("cy")?.toFloatOrNull()?.takeIf { it > 0f } ?: DEFAULT_CY
            val aspectRatio = (slideCx / slideCy).coerceIn(0.6f, 2.5f)

            val slidePaths = mutableListOf<String>()
            val sldIdLst = firstDescendant(presDoc.documentElement, "sldIdLst")
            if (sldIdLst != null) {
                for (child in childElements(sldIdLst)) {
                    if (localNameOf(child) == "sldId") {
                        val rId = relIdAttribute(child)
                        val rel = rId?.let { presRels[it] }
                        if (rel != null) {
                            slidePaths.add(resolveZipPath("ppt/presentation.xml", rel.target))
                        }
                    }
                }
            }
            if (slidePaths.isEmpty()) {
                val regex = Regex("^ppt/slides/slide(\\d+)\\.xml$", RegexOption.IGNORE_CASE)
                slidePaths.addAll(
                    zip.entries().asSequence()
                        .map { it.name }
                        .filter { regex.matches(it) }
                        .sortedBy { regex.find(it)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE }
                        .toList()
                )
            }

            val slideIndexByPath = slidePaths.withIndex().associate { (i, p) ->
                p.lowercase(Locale.US) to i
            }

            val parsedSlides = slidePaths.mapIndexedNotNull { slideIdx, slidePath ->
                val entry = zip.getEntry(slidePath) ?: return@mapIndexedNotNull null
                val slideDoc = zip.getInputStream(entry).use(::parseXml)
                val relsPath = relsPathFor(slidePath)
                val slideRels = parseRels(zip, relsPath)

                val bgArgb = parseBackgroundColor(slideDoc.documentElement)
                val collectedLinks = mutableListOf<Pair<String, PptxLinkTarget>>()
                val elements = mutableListOf<PptxSlideElement>()

                val spTree = firstDescendant(slideDoc.documentElement, "spTree")
                if (spTree != null) {
                    parseContainerChildren(
                        zip = zip,
                        slidePath = slidePath,
                        container = spTree,
                        rels = slideRels,
                        slideIndexByPath = slideIndexByPath,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        parentOffX = 0f,
                        parentOffY = 0f,
                        parentScaleX = 1f,
                        parentScaleY = 1f,
                        outElements = elements,
                        outLinks = collectedLinks,
                        imageDecoder = imageDecoder
                    )
                }

                PptxSlide(
                    index = slideIdx,
                    backgroundColorArgb = bgArgb,
                    elements = elements,
                    allLinks = collectedLinks.distinctBy { it.second }
                )
            }

            PptxPresentation(
                aspectRatio = aspectRatio,
                slides = parsedSlides
            )
        }
    }

    private fun parseContainerChildren(
        zip: ZipFile,
        slidePath: String,
        container: Element,
        rels: Map<String, PptxRelEntry>,
        slideIndexByPath: Map<String, Int>,
        slideCx: Float,
        slideCy: Float,
        parentOffX: Float,
        parentOffY: Float,
        parentScaleX: Float,
        parentScaleY: Float,
        outElements: MutableList<PptxSlideElement>,
        outLinks: MutableList<Pair<String, PptxLinkTarget>>,
        imageDecoder: (ByteArray) -> Bitmap?
    ) {
        for (child in childElements(container)) {
            when (localNameOf(child)) {
                "grpSp" -> {
                    val grpSpPr = firstChild(child, "grpSpPr")
                    val xfrm = grpSpPr?.let { firstChild(it, "xfrm") }
                    val off = xfrm?.let { firstChild(it, "off") }
                    val ext = xfrm?.let { firstChild(it, "ext") }
                    val chOff = xfrm?.let { firstChild(it, "chOff") }
                    val chExt = xfrm?.let { firstChild(it, "chExt") }

                    val gx = off?.getAttribute("x")?.toFloatOrNull() ?: 0f
                    val gy = off?.getAttribute("y")?.toFloatOrNull() ?: 0f
                    val gw = ext?.getAttribute("cx")?.toFloatOrNull() ?: slideCx
                    val gh = ext?.getAttribute("cy")?.toFloatOrNull() ?: slideCy
                    val cx = chOff?.getAttribute("x")?.toFloatOrNull() ?: gx
                    val cy = chOff?.getAttribute("y")?.toFloatOrNull() ?: gy
                    val cw = chExt?.getAttribute("cx")?.toFloatOrNull()?.takeIf { it > 0f } ?: gw
                    val ch = chExt?.getAttribute("cy")?.toFloatOrNull()?.takeIf { it > 0f } ?: gh

                    val newScaleX = parentScaleX * (gw / cw)
                    val newScaleY = parentScaleY * (gh / ch)
                    val newOffX = parentOffX + (gx - cx * (gw / cw)) * parentScaleX
                    val newOffY = parentOffY + (gy - cy * (gh / ch)) * parentScaleY

                    parseContainerChildren(
                        zip = zip,
                        slidePath = slidePath,
                        container = child,
                        rels = rels,
                        slideIndexByPath = slideIndexByPath,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        parentOffX = newOffX,
                        parentOffY = newOffY,
                        parentScaleX = newScaleX,
                        parentScaleY = newScaleY,
                        outElements = outElements,
                        outLinks = outLinks,
                        imageDecoder = imageDecoder
                    )
                }

                "sp" -> {
                    val spPr = firstChild(child, "spPr")
                    val rect = extractNormalizedRect(
                        xfrm = spPr?.let { firstChild(it, "xfrm") },
                        slideCx = slideCx,
                        slideCy = slideCy,
                        parentOffX = parentOffX,
                        parentOffY = parentOffY,
                        parentScaleX = parentScaleX,
                        parentScaleY = parentScaleY
                    ) ?: continue

                    val fillArgb = spPr?.let { extractSolidFillArgb(it) }
                    val cNvPr = firstChild(child, "nvSpPr")?.let { firstChild(it, "cNvPr") }
                    val shapeLink = cNvPr?.let { parseHyperlinkFromNode(it, slidePath, rels, slideIndexByPath) }

                    val txBody = firstChild(child, "txBody")
                    val paragraphs = if (txBody != null) {
                        parseTextBody(txBody, slidePath, rels, slideIndexByPath, outLinks)
                    } else {
                        emptyList()
                    }
                    if (shapeLink != null) {
                        val label = paragraphs.joinToString(" ") { p -> p.runs.joinToString("") { it.text } }
                            .trim()
                            .ifEmpty { linkDisplayLabel(shapeLink) }
                        outLinks.add(label to shapeLink)
                    }

                    if (paragraphs.isNotEmpty() || fillArgb != null || shapeLink != null) {
                        outElements.add(
                            PptxSlideElement.TextShape(
                                x = rect[0],
                                y = rect[1],
                                width = rect[2],
                                height = rect[3],
                                paragraphs = paragraphs,
                                fillColorArgb = fillArgb,
                                shapeLink = shapeLink
                            )
                        )
                    }
                }

                "pic" -> {
                    val spPr = firstChild(child, "spPr")
                    val rect = extractNormalizedRect(
                        xfrm = spPr?.let { firstChild(it, "xfrm") },
                        slideCx = slideCx,
                        slideCy = slideCy,
                        parentOffX = parentOffX,
                        parentOffY = parentOffY,
                        parentScaleX = parentScaleX,
                        parentScaleY = parentScaleY
                    ) ?: continue

                    val cNvPr = firstChild(child, "nvPicPr")?.let { firstChild(it, "cNvPr") }
                    val picLink = cNvPr?.let { parseHyperlinkFromNode(it, slidePath, rels, slideIndexByPath) }
                    val descr = cNvPr?.getAttribute("descr")?.takeIf { it.isNotBlank() }
                        ?: cNvPr?.getAttribute("name")?.takeIf { it.isNotBlank() }
                        ?: "Slide image"

                    val blip = firstDescendant(child, "blip")
                    val embedId = blip?.let { embedIdAttribute(it) }
                    val mediaRel = embedId?.let { rels[it] }
                    val bitmap = if (mediaRel != null && !mediaRel.isExternal) {
                        val mediaPath = resolveZipPath(slidePath, mediaRel.target)
                        val mediaEntry = zip.getEntry(mediaPath)
                        if (mediaEntry != null && (mediaEntry.size in 1..MAX_MEDIA_BYTES || mediaEntry.size == -1L)) {
                            runCatching {
                                val bytes = zip.getInputStream(mediaEntry).use { it.readBytes() }
                                if (bytes.size <= MAX_MEDIA_BYTES) imageDecoder(bytes) else null
                            }.getOrNull()
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    if (picLink != null) {
                        outLinks.add(descr to picLink)
                    }
                    outElements.add(
                        PptxSlideElement.ImageElement(
                            x = rect[0],
                            y = rect[1],
                            width = rect[2],
                            height = rect[3],
                            bitmap = bitmap,
                            contentDescription = descr,
                            link = picLink
                        )
                    )
                }

                "graphicFrame" -> {
                    val xfrm = firstChild(child, "xfrm")
                    val tbl = firstDescendant(child, "tbl") ?: continue
                    val rect = extractNormalizedRect(
                        xfrm = xfrm,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        parentOffX = parentOffX,
                        parentOffY = parentOffY,
                        parentScaleX = parentScaleX,
                        parentScaleY = parentScaleY
                    ) ?: floatArrayOf(0.05f, 0.2f, 0.9f, 0.6f)

                    val rows = mutableListOf<List<PptxTableCell>>()
                    for (tr in childElements(tbl)) {
                        if (localNameOf(tr) != "tr") continue
                        val cells = mutableListOf<PptxTableCell>()
                        for (tc in childElements(tr)) {
                            if (localNameOf(tc) != "tc") continue
                            val txBody = firstChild(tc, "txBody")
                            val tcPr = firstChild(tc, "tcPr")
                            val fill = tcPr?.let { extractSolidFillArgb(it) }
                            val paragraphs = if (txBody != null) {
                                parseTextBody(txBody, slidePath, rels, slideIndexByPath, outLinks)
                            } else {
                                emptyList()
                            }
                            val text = paragraphs.joinToString("\n") { p ->
                                p.runs.joinToString("") { it.text }
                            }.trim()
                            val firstLink = paragraphs.firstNotNullOfOrNull { p ->
                                p.runs.firstNotNullOfOrNull { it.link }
                            }
                            cells.add(PptxTableCell(text = text, fillColorArgb = fill, link = firstLink))
                        }
                        if (cells.isNotEmpty()) rows.add(cells)
                    }
                    if (rows.isNotEmpty()) {
                        outElements.add(
                            PptxSlideElement.TableElement(
                                x = rect[0],
                                y = rect[1],
                                width = rect[2],
                                height = rect[3],
                                rows = rows
                            )
                        )
                    }
                }
            }
        }
    }

    private fun parseTextBody(
        txBody: Element,
        slidePath: String,
        rels: Map<String, PptxRelEntry>,
        slideIndexByPath: Map<String, Int>,
        outLinks: MutableList<Pair<String, PptxLinkTarget>>
    ): List<PptxParagraph> {
        val paragraphs = mutableListOf<PptxParagraph>()
        for (child in childElements(txBody)) {
            if (localNameOf(child) != "p") continue
            val pPr = firstChild(child, "pPr")
            val alignment = when (pPr?.getAttribute("algn")?.lowercase(Locale.US)) {
                "ctr" -> PptxAlign.CENTER
                "r" -> PptxAlign.END
                "just" -> PptxAlign.JUSTIFY
                else -> PptxAlign.START
            }
            val hasBulletChar = pPr?.let { firstChild(it, "buChar") }?.getAttribute("char")
            val hasAutoNum = pPr?.let { firstChild(it, "buAutoNum") } != null
            val hasBuNone = pPr?.let { firstChild(it, "buNone") } != null
            val bulletPrefix = when {
                hasBuNone -> ""
                !hasBulletChar.isNullOrBlank() -> "$hasBulletChar "
                hasAutoNum -> "• "
                else -> ""
            }

            val runs = mutableListOf<PptxTextRun>()
            for (pChild in childElements(child)) {
                when (localNameOf(pChild)) {
                    "r" -> {
                        val tEl = firstChild(pChild, "t")
                        val rawText = tEl?.textContent.orEmpty()
                        if (rawText.isEmpty()) continue
                        val rPr = firstChild(pChild, "rPr")
                        val convertedText = maybeConvertBijoyRun(rawText, rPr)
                        val fontSizeSp = rPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f)
                            ?.coerceIn(6f, 96f) ?: 16f
                        val isBold = rPr?.getAttribute("b") == "1" ||
                            rPr?.getAttribute("b")?.equals("true", ignoreCase = true) == true
                        val isItalic = rPr?.getAttribute("i") == "1" ||
                            rPr?.getAttribute("i")?.equals("true", ignoreCase = true) == true
                        val colorArgb = rPr?.let { extractSolidFillArgb(it) }
                        val link = rPr?.let { parseHyperlinkFromNode(it, slidePath, rels, slideIndexByPath) }
                        if (link != null) {
                            outLinks.add(convertedText.trim().ifEmpty { linkDisplayLabel(link) } to link)
                        }
                        runs.add(
                            PptxTextRun(
                                text = convertedText,
                                fontSizeSp = fontSizeSp,
                                isBold = isBold,
                                isItalic = isItalic,
                                colorArgb = colorArgb,
                                link = link
                            )
                        )
                    }
                    "fld" -> {
                        val tEl = firstChild(pChild, "t")
                        val text = tEl?.textContent.orEmpty()
                        if (text.isNotEmpty()) {
                            runs.add(PptxTextRun(text = text))
                        }
                    }
                    "br" -> {
                        runs.add(PptxTextRun(text = "\n"))
                    }
                }
            }
            if (runs.isNotEmpty()) {
                paragraphs.add(
                    PptxParagraph(
                        runs = runs,
                        alignment = alignment,
                        bulletPrefix = bulletPrefix
                    )
                )
            }
        }
        return paragraphs
    }

    private fun maybeConvertBijoyRun(rawText: String, rPr: Element?): String {
        if (rPr == null) return rawText
        val typefaces = listOfNotNull(
            firstChild(rPr, "latin")?.getAttribute("typeface"),
            firstChild(rPr, "cs")?.getAttribute("typeface"),
            firstChild(rPr, "ea")?.getAttribute("typeface")
        )
        return if (typefaces.any { BijoyToUnicodePreProcessor.isBijoyFont(it) }) {
            BijoyToUnicodePreProcessor.convertBijoyToUnicode(rawText)
        } else {
            rawText
        }
    }

    private fun parseHyperlinkFromNode(
        node: Element,
        slidePath: String,
        rels: Map<String, PptxRelEntry>,
        slideIndexByPath: Map<String, Int>
    ): PptxLinkTarget? {
        val hlink = firstChild(node, "hlinkClick") ?: return null
        val rId = relIdAttribute(hlink) ?: return null
        val rel = rels[rId] ?: return null
        return if (rel.isExternal) {
            val url = rel.target.trim()
            if (url.isNotEmpty()) PptxLinkTarget.External(url) else null
        } else {
            val resolved = resolveZipPath(slidePath, rel.target).lowercase(Locale.US)
            val idx = slideIndexByPath[resolved]
            if (idx != null) {
                PptxLinkTarget.Slide(idx)
            } else if (rel.target.startsWith("http://", true) ||
                rel.target.startsWith("https://", true) ||
                rel.target.startsWith("mailto:", true) ||
                rel.target.startsWith("tel:", true)
            ) {
                PptxLinkTarget.External(rel.target.trim())
            } else {
                null
            }
        }
    }

    private fun parseBackgroundColor(slideRoot: Element): Long? {
        val bg = firstDescendant(slideRoot, "bg") ?: return null
        val bgPr = firstChild(bg, "bgPr") ?: return null
        return extractSolidFillArgb(bgPr)
    }

    private fun extractSolidFillArgb(parent: Element): Long? {
        val solidFill = firstChild(parent, "solidFill") ?: return null
        val srgb = firstChild(solidFill, "srgbClr") ?: return null
        val hex = srgb.getAttribute("val").trim()
        return parseHexRgbArgb(hex)
    }

    private fun parseHexRgbArgb(hex: String): Long? {
        if (hex.length != 6) return null
        val rgb = hex.toLongOrNull(16) ?: return null
        return 0xFF000000L or rgb
    }

    private fun extractNormalizedRect(
        xfrm: Element?,
        slideCx: Float,
        slideCy: Float,
        parentOffX: Float,
        parentOffY: Float,
        parentScaleX: Float,
        parentScaleY: Float
    ): FloatArray? {
        if (xfrm == null) return null
        val off = firstChild(xfrm, "off") ?: return null
        val ext = firstChild(xfrm, "ext") ?: return null
        val rawX = off.getAttribute("x").toFloatOrNull() ?: return null
        val rawY = off.getAttribute("y").toFloatOrNull() ?: return null
        val rawW = ext.getAttribute("cx").toFloatOrNull() ?: return null
        val rawH = ext.getAttribute("cy").toFloatOrNull() ?: return null
        if (rawW <= 0f || rawH <= 0f) return null

        val nx = ((parentOffX + rawX * parentScaleX) / slideCx).coerceIn(0f, 1f)
        val ny = ((parentOffY + rawY * parentScaleY) / slideCy).coerceIn(0f, 1f)
        val nw = ((rawW * parentScaleX) / slideCx).coerceIn(0.01f, 1f - nx)
        val nh = ((rawH * parentScaleY) / slideCy).coerceIn(0.01f, 1f - ny)
        return floatArrayOf(nx, ny, nw, nh)
    }

    private fun parseRels(zip: ZipFile, relsPath: String): Map<String, PptxRelEntry> {
        val entry = zip.getEntry(relsPath) ?: return emptyMap()
        val doc = runCatching { zip.getInputStream(entry).use(::parseXml) }.getOrNull() ?: return emptyMap()
        val map = mutableMapOf<String, PptxRelEntry>()
        for (child in childElements(doc.documentElement)) {
            if (localNameOf(child) != "Relationship") continue
            val id = child.getAttribute("Id")
            val type = child.getAttribute("Type")
            val target = child.getAttribute("Target")
            val mode = child.getAttribute("TargetMode")
            if (id.isNotBlank() && target.isNotBlank()) {
                map[id] = PptxRelEntry(
                    id = id,
                    type = type,
                    target = target,
                    isExternal = mode.equals("External", ignoreCase = true)
                )
            }
        }
        return map
    }

    private fun relsPathFor(partPath: String): String {
        val slash = partPath.lastIndexOf('/')
        return if (slash < 0) "_rels/$partPath.rels"
        else "${partPath.substring(0, slash)}/_rels/${partPath.substring(slash + 1)}.rels"
    }

    internal fun resolveZipPath(basePartPath: String, target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val baseDir = basePartPath.substringBeforeLast('/', missingDelimiterValue = "")
        val combined = if (baseDir.isEmpty()) target else "$baseDir/$target"
        val segments = mutableListOf<String>()
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments.add(part)
            }
        }
        return segments.joinToString("/")
    }

    private fun parseXml(stream: java.io.InputStream): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return factory.newDocumentBuilder().parse(stream)
    }

    private fun localNameOf(node: Node): String =
        node.localName ?: node.nodeName.substringAfter(':')

    private fun childElements(parent: Element): List<Element> {
        val list = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n is Element) list.add(n)
        }
        return list
    }

    private fun firstChild(parent: Element, localName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n is Element && localNameOf(n) == localName) return n
        }
        return null
    }

    private fun firstDescendant(root: Element, localName: String): Element? {
        val nodes = root.getElementsByTagNameNS("*", localName)
        if (nodes.length > 0) return nodes.item(0) as? Element
        val fallback = root.getElementsByTagName(localName)
        return if (fallback.length > 0) fallback.item(0) as? Element else null
    }

    private fun relIdAttribute(element: Element): String? {
        val ns = element.getAttributeNS(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
            "id"
        )
        if (ns.isNotBlank()) return ns
        return element.getAttribute("r:id").takeIf { it.isNotBlank() }
    }

    private fun embedIdAttribute(element: Element): String? {
        val ns = element.getAttributeNS(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
            "embed"
        )
        if (ns.isNotBlank()) return ns
        return element.getAttribute("r:embed").takeIf { it.isNotBlank() }
    }

    private fun linkDisplayLabel(link: PptxLinkTarget): String = when (link) {
        is PptxLinkTarget.External -> link.url
        is PptxLinkTarget.Slide -> "Go to slide ${link.slideIndex + 1}"
    }

    private fun decodeSampledBitmap(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxDim / sampleSize > MAX_IMAGE_DIM_PX) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()
}
