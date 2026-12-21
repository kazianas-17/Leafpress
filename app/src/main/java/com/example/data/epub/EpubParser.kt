package com.example.data.epub

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Xml
import com.example.domain.model.ReaderComfortSettings
import com.example.domain.model.ReaderFontFamily
import com.example.domain.model.ReaderPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

data class EpubChapter(
    val index: Int,
    val title: String,
    val href: String,
    val localFilePath: String,
    val isCover: Boolean = false,
    val coverFilePath: String? = null
)

data class ParsedEpubBook(
    val bookKey: String,
    val title: String,
    val author: String?,
    val cacheDirPath: String,
    val coverImagePath: String?,
    val chapters: List<EpubChapter>
) {
    val hasCoverSection: Boolean
        get() = chapters.firstOrNull()?.isCover == true

    val contentChapterCount: Int
        get() = chapters.count { !it.isCover }.coerceAtLeast(1)
}

data class EpubQuickMetadata(
    val title: String?,
    val author: String?,
    val chapterCount: Int,
    val coverImagePath: String?
)

/**
 * Pure-Kotlin EPUB 2 & EPUB 3 parser backed by java.util.zip.ZipInputStream and Android's
 * native XmlPullParser on Dispatchers.IO.
 *
 * Parses META-INF/container.xml, OPF metadata/manifest/spine/cover, and nav.xhtml / toc.ncx,
 * extracting chapter assets into a deterministic per-book cache directory with zip-slip and size guards.
 */
class EpubParser(private val context: Context) {

    companion object {
        private const val MAX_EPUB_ENTRIES = 1500
        private const val MAX_EPUB_TOTAL_BYTES = 48L * 1024L * 1024L // 48 MB uncompressed cap
        private const val MAX_SINGLE_ENTRY_BYTES = 12L * 1024L * 1024L
        private const val MAX_INLINE_IMAGE_BYTES = 3 * 1024 * 1024 // 3 MB per image
    }

    private fun openStream(uriString: String): InputStream {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file" || uri.scheme == null) {
            return FileInputStream(File(uri.path ?: uriString))
        }
        return context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open EPUB stream: $uriString")
    }

    suspend fun parseBook(uriString: String, fallbackTitle: String = "EPUB Book"): ParsedEpubBook =
        withContext(Dispatchers.IO) {
            val bookKey = sha256Short(uriString)
            val cacheRoot = File(context.cacheDir, "epub_books/$bookKey").apply { mkdirs() }
            val markerFile = File(cacheRoot, ".extracted_v1")

            if (!markerFile.exists()) {
                extractZipSafely(uriString, cacheRoot)
                markerFile.writeText("ok")
            }

            parseExtractedDirectory(
                bookKey = bookKey,
                cacheRoot = cacheRoot,
                fallbackTitle = fallbackTitle
            )
        }

    /**
     * Quickly parses book title, author, content chapter count (excluding Cover), and extracts
     * embedded cover art into durable filesDir/epub_covers/ for instant Bookshelf rendering.
     */
    suspend fun inspectMetadata(uriString: String, fallbackTitle: String): EpubQuickMetadata =
        withContext(Dispatchers.IO) {
            runCatching {
                val parsed = parseBook(uriString, fallbackTitle)
                EpubQuickMetadata(
                    title = parsed.title.takeIf { it.isNotBlank() },
                    author = parsed.author,
                    chapterCount = parsed.contentChapterCount,
                    coverImagePath = parsed.coverImagePath
                )
            }.getOrElse {
                EpubQuickMetadata(
                    title = fallbackTitle,
                    author = null,
                    chapterCount = 1,
                    coverImagePath = null
                )
            }
        }

    /**
     * Loads a chapter's extracted XHTML/HTML from disk, sanitizes active scripts/handlers,
     * and injects Leafpress's Reading Comfort CSS theme. Relative local images resolve natively
     * via WebView baseUrl ("file://<chapterDir>/") when allowFileAccess = true.
     */
    suspend fun renderChapterHtml(
        chapter: EpubChapter,
        comfort: ReaderComfortSettings,
        inlineImages: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        if (chapter.isCover && !chapter.coverFilePath.isNullOrBlank()) {
            val coverFile = File(chapter.coverFilePath)
            val bodyHtml = if (coverFile.exists() && coverFile.length() in 1..MAX_INLINE_IMAGE_BYTES) {
                val mime = guessImageMime(coverFile.name)
                val b64 = Base64.encodeToString(coverFile.readBytes(), Base64.NO_WRAP)
                """
                    <div class="leafpress-cover-wrap">
                      <img class="leafpress-cover-img" src="data:${mime};base64,${b64}" alt="Book Cover" />
                    </div>
                """.trimIndent()
            } else {
                """
                    <div class="leafpress-cover-wrap">
                      <p><em>Cover image unavailable.</em></p>
                    </div>
                """.trimIndent()
            }
            return@withContext wrapChapterWithComfortCss(bodyHtml, comfort, isCoverPage = true)
        }

        val chapterFile = File(chapter.localFilePath)
        val rawHtml = if (chapterFile.exists()) {
            chapterFile.readText(Charsets.UTF_8)
        } else {
            "<p><em>Chapter file unavailable.</em></p>"
        }
        val bodyOnly = sanitizeChapterHtml(rawHtml)
        val processedBody = if (inlineImages) {
            inlineLocalImages(bodyOnly, chapterFile.parentFile)
        } else {
            bodyOnly
        }
        val finalBody = if (chapter.isCover) {
            """<div class="leafpress-cover-wrap">$processedBody</div>"""
        } else {
            processedBody
        }
        wrapChapterWithComfortCss(finalBody, comfort, isCoverPage = chapter.isCover)
    }

    internal fun parseExtractedDirectory(
        bookKey: String,
        cacheRoot: File,
        fallbackTitle: String
    ): ParsedEpubBook {
        val containerFile = findFileIgnoreCase(cacheRoot, "META-INF/container.xml")
        val opfRelative = containerFile?.let { extractOpfPath(it.readBytes()) }
            ?: findFirstFileByExtension(cacheRoot, ".opf")?.relativeTo(cacheRoot)?.path?.replace('\\', '/')

        if (opfRelative == null) {
            val fallbackChapters = collectFallbackHtmlFiles(cacheRoot)
            return ParsedEpubBook(
                bookKey = bookKey,
                title = fallbackTitle,
                author = null,
                cacheDirPath = cacheRoot.absolutePath,
                coverImagePath = null,
                chapters = fallbackChapters
            )
        }

        val opfFile = File(cacheRoot, opfRelative)
        val opfDir = opfFile.parentFile ?: cacheRoot
        val opfData = parseOpf(opfFile.readBytes())

        // Parse Table of Contents titles (prefer EPUB 3 nav.xhtml, fallback to EPUB 2 toc.ncx)
        val tocTitles = mutableMapOf<String, String>()
        val navItem = opfData.manifest.values.firstOrNull {
            it.properties.contains("nav", ignoreCase = true)
        }
        if (navItem != null) {
            val navFile = resolveRelativeFile(opfDir, navItem.href, cacheRoot)
            if (navFile != null && navFile.exists()) {
                parseNavXhtmlTitles(navFile.readBytes(), navFile.parentFile ?: opfDir, cacheRoot, tocTitles)
            }
        }
        if (tocTitles.isEmpty()) {
            val ncxItem = opfData.manifest.values.firstOrNull {
                it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) ||
                    it.href.lowercase(Locale.US).endsWith(".ncx")
            }
            if (ncxItem != null) {
                val ncxFile = resolveRelativeFile(opfDir, ncxItem.href, cacheRoot)
                if (ncxFile != null && ncxFile.exists()) {
                    parseNcxTitles(ncxFile.readBytes(), ncxFile.parentFile ?: opfDir, cacheRoot, tocTitles)
                }
            }
        }

        // Resolve cover image using strict 4-step fallback order & persist to filesDir/epub_covers/
        val resolvedCoverSourceFile = resolveCoverSourceFile(opfData, opfDir, cacheRoot)
        val durableCoverPath = persistCoverImage(bookKey, resolvedCoverSourceFile)
        val coverImageFileName = resolvedCoverSourceFile?.name?.lowercase(Locale.US)

        // Build ordered sections from spine
        val chapters = mutableListOf<EpubChapter>()
        var nonCoverCount = 0
        opfData.spineIdRefs.forEach { idRef ->
            val manifestItem = opfData.manifest[idRef] ?: return@forEach
            val chapterFile = resolveRelativeFile(opfDir, manifestItem.href, cacheRoot) ?: return@forEach
            if (!chapterFile.exists()) return@forEach

            val isSpineCover = chapters.isEmpty() && isCoverSpineItem(
                item = manifestItem,
                chapterFile = chapterFile,
                coverImageFileName = coverImageFileName
            )

            val relKey = chapterFile.relativeTo(cacheRoot).path.replace('\\', '/').lowercase(Locale.US)
            val title = if (isSpineCover) {
                "Cover"
            } else {
                nonCoverCount++
                tocTitles[relKey]
                    ?: tocTitles[manifestItem.href.substringBefore('#').lowercase(Locale.US)]
                    ?: extractHtmlTitle(chapterFile)
                    ?: "Chapter $nonCoverCount"
            }

            chapters.add(
                EpubChapter(
                    index = chapters.size,
                    title = title,
                    href = manifestItem.href,
                    localFilePath = chapterFile.absolutePath,
                    isCover = isSpineCover,
                    coverFilePath = if (isSpineCover) durableCoverPath else null
                )
            )
        }

        val resolvedChapters = if (chapters.isNotEmpty()) chapters else collectFallbackHtmlFiles(cacheRoot)
        val hasExistingCover = resolvedChapters.firstOrNull()?.isCover == true
        val finalChapters = if (!hasExistingCover && !durableCoverPath.isNullOrBlank()) {
            val coverSection = EpubChapter(
                index = 0,
                title = "Cover",
                href = "__leafpress_cover__",
                localFilePath = "",
                isCover = true,
                coverFilePath = durableCoverPath
            )
            buildList(resolvedChapters.size + 1) {
                add(coverSection)
                resolvedChapters.forEachIndexed { idx, ch ->
                    add(ch.copy(index = idx + 1))
                }
            }
        } else {
            resolvedChapters.mapIndexed { idx, ch -> ch.copy(index = idx) }
        }

        val cleanTitle = opfData.title?.takeIf { it.isNotBlank() } ?: fallbackTitle

        return ParsedEpubBook(
            bookKey = bookKey,
            title = cleanTitle,
            author = opfData.author?.takeIf { it.isNotBlank() },
            cacheDirPath = cacheRoot.absolutePath,
            coverImagePath = durableCoverPath,
            chapters = finalChapters
        )
    }

    private fun extractZipSafely(uriString: String, targetDir: File) {
        val canonicalRoot = targetDir.canonicalPath
        var entryCount = 0
        var totalBytes = 0L

        openStream(uriString).use { input ->
            ZipInputStream(input).use { zis ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_EPUB_ENTRIES) break

                    val safeRel = sanitizeZipPath(entry.name)
                    if (safeRel == null || entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }

                    val outFile = File(targetDir, safeRel)
                    val canonicalOut = outFile.canonicalPath
                    if (!canonicalOut.startsWith(canonicalRoot + File.separator)) {
                        zis.closeEntry()
                        continue // Zip-slip guard
                    }

                    outFile.parentFile?.mkdirs()
                    var entryBytes = 0L
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            entryBytes += read
                            totalBytes += read
                            if (entryBytes > MAX_SINGLE_ENTRY_BYTES || totalBytes > MAX_EPUB_TOTAL_BYTES) {
                                break
                            }
                            fos.write(buffer, 0, read)
                        }
                    }
                    zis.closeEntry()
                    if (totalBytes > MAX_EPUB_TOTAL_BYTES) break
                }
            }
        }
    }

    private data class OpfManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String
    )

    private data class OpfData(
        val title: String?,
        val author: String?,
        val coverMetaId: String?,
        val manifest: Map<String, OpfManifestItem>,
        val spineIdRefs: List<String>
    )

    private fun extractOpfPath(containerBytes: ByteArray): String? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(containerBytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "rootfile") {
                val fullPath = parser.getAttributeValue(null, "full-path")
                if (!fullPath.isNullOrBlank()) return sanitizeZipPath(fullPath)
            }
            event = parser.next()
        }
        return null
    }

    private fun parseOpf(opfBytes: ByteArray): OpfData {
        var title: String? = null
        var author: String? = null
        var coverMetaId: String? = null
        val manifest = linkedMapOf<String, OpfManifestItem>()
        val spine = mutableListOf<String>()

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(opfBytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name.lowercase(Locale.US)) {
                    "title" -> {
                        if (title == null) {
                            title = readElementText(parser).trim().takeIf { it.isNotBlank() }
                        }
                    }
                    "creator" -> {
                        if (author == null) {
                            author = readElementText(parser).trim().takeIf { it.isNotBlank() }
                        }
                    }
                    "meta" -> {
                        val name = parser.getAttributeValue(null, "name")
                        val content = parser.getAttributeValue(null, "content")
                        if (name.equals("cover", ignoreCase = true) && !content.isNullOrBlank()) {
                            coverMetaId = content.trim()
                        }
                    }
                    "item" -> {
                        val id = parser.getAttributeValue(null, "id").orEmpty()
                        val href = parser.getAttributeValue(null, "href").orEmpty()
                        val mediaType = parser.getAttributeValue(null, "media-type").orEmpty()
                        val properties = parser.getAttributeValue(null, "properties").orEmpty()
                        if (id.isNotBlank() && href.isNotBlank()) {
                            manifest[id] = OpfManifestItem(
                                id = id,
                                href = decodeHref(href),
                                mediaType = mediaType,
                                properties = properties
                            )
                        }
                    }
                    "itemref" -> {
                        val idref = parser.getAttributeValue(null, "idref")
                        val linear = parser.getAttributeValue(null, "linear")
                        if (!idref.isNullOrBlank() && !linear.equals("no", ignoreCase = true)) {
                            spine.add(idref)
                        }
                    }
                }
            }
            event = parser.next()
        }
        return OpfData(title, author, coverMetaId, manifest, spine)
    }

    private fun parseNavXhtmlTitles(
        navBytes: ByteArray,
        navDir: File,
        cacheRoot: File,
        outMap: MutableMap<String, String>
    ) {
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(ByteArrayInputStream(navBytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name.equals("a", ignoreCase = true)) {
                    val href = parser.getAttributeValue(null, "href")
                    val label = readElementText(parser).replace(Regex("\\s+"), " ").trim()
                    if (!href.isNullOrBlank() && label.isNotBlank()) {
                        val cleanHref = decodeHref(href.substringBefore('#'))
                        val resolved = resolveRelativeFile(navDir, cleanHref)
                        if (resolved != null) {
                            val key = resolved.relativeTo(cacheRoot).path.replace('\\', '/').lowercase(Locale.US)
                            outMap.putIfAbsent(key, label)
                        }
                        outMap.putIfAbsent(cleanHref.lowercase(Locale.US), label)
                    }
                }
                event = parser.next()
            }
        }
    }

    private fun parseNcxTitles(
        ncxBytes: ByteArray,
        ncxDir: File,
        cacheRoot: File,
        outMap: MutableMap<String, String>
    ) {
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(ByteArrayInputStream(ncxBytes), "UTF-8")
            var event = parser.eventType
            var currentLabel: String? = null
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name.lowercase(Locale.US)) {
                        "text" -> {
                            val txt = readElementText(parser).replace(Regex("\\s+"), " ").trim()
                            if (txt.isNotBlank()) currentLabel = txt
                        }
                        "content" -> {
                            val src = parser.getAttributeValue(null, "src")
                            val label = currentLabel
                            if (!src.isNullOrBlank() && !label.isNullOrBlank()) {
                                val cleanSrc = decodeHref(src.substringBefore('#'))
                                val resolved = resolveRelativeFile(ncxDir, cleanSrc)
                                if (resolved != null) {
                                    val key = resolved.relativeTo(cacheRoot).path.replace('\\', '/').lowercase(Locale.US)
                                    outMap.putIfAbsent(key, label)
                                }
                                outMap.putIfAbsent(cleanSrc.lowercase(Locale.US), label)
                            }
                        }
                    }
                }
                event = parser.next()
            }
        }
    }

    /**
     * Resolves the cover image file inside the extracted EPUB cache using a 4-step fallback order:
     * 1. OPF manifest item with properties containing "cover-image"
     * 2. OPF metadata <meta name="cover" content="..."/> matching manifest item id (or href)
     * 3. First <img> / <image> inside spine item 0 if spine item 0 is a cover XHTML page
     * 4. Any manifest image MIME item whose id or href contains "cover"
     */
    private fun resolveCoverSourceFile(
        opfData: OpfData,
        opfDir: File,
        cacheRoot: File
    ): File? {
        fun validImageFile(candidate: File?): File? =
            candidate?.takeIf { it.exists() && it.isFile && it.length() in 1..MAX_INLINE_IMAGE_BYTES }

        // 1. Manifest <item properties="...cover-image...">
        val propCoverItem = opfData.manifest.values.firstOrNull {
            it.properties.contains("cover-image", ignoreCase = true)
        }
        validImageFile(propCoverItem?.let { resolveRelativeFile(opfDir, it.href, cacheRoot) })?.let {
            return it
        }

        // 2. Metadata <meta name="cover" content="..."/> matching manifest id (or href fallback)
        val metaId = opfData.coverMetaId
        if (!metaId.isNullOrBlank()) {
            val metaItem = opfData.manifest[metaId]
                ?: opfData.manifest.values.firstOrNull {
                    it.id.equals(metaId, ignoreCase = true) ||
                        it.href.equals(metaId, ignoreCase = true) ||
                        it.href.endsWith("/$metaId", ignoreCase = true)
                }
            if (metaItem != null) {
                val resolved = resolveRelativeFile(opfDir, metaItem.href, cacheRoot)
                if (metaItem.mediaType.startsWith("image/", ignoreCase = true) || isImageFilename(metaItem.href)) {
                    validImageFile(resolved)?.let { return it }
                } else if (resolved != null && resolved.exists()) {
                    extractFirstImageFromXhtml(resolved, cacheRoot)?.let { img ->
                        validImageFile(img)?.let { return it }
                    }
                }
            } else {
                validImageFile(resolveRelativeFile(opfDir, metaId, cacheRoot))?.let { return it }
            }
        }

        // 3. Spine item 0 if it is a cover XHTML page — extract its first <img> or <image>
        val firstSpineId = opfData.spineIdRefs.firstOrNull()
        val firstSpineItem = firstSpineId?.let { opfData.manifest[it] }
        if (firstSpineItem != null && (
                firstSpineItem.id.contains("cover", ignoreCase = true) ||
                    firstSpineItem.href.contains("cover", ignoreCase = true) ||
                    firstSpineItem.properties.contains("cover", ignoreCase = true)
                )
        ) {
            val coverXhtmlFile = resolveRelativeFile(opfDir, firstSpineItem.href, cacheRoot)
            if (coverXhtmlFile != null && coverXhtmlFile.exists()) {
                extractFirstImageFromXhtml(coverXhtmlFile, cacheRoot)?.let { img ->
                    validImageFile(img)?.let { return it }
                }
            }
        }

        // 4. Any manifest image/* whose id or href contains "cover"
        val heuristicItem = opfData.manifest.values.firstOrNull {
            (it.mediaType.startsWith("image/", ignoreCase = true) || isImageFilename(it.href)) &&
                (it.id.contains("cover", ignoreCase = true) || it.href.contains("cover", ignoreCase = true))
        }
        return validImageFile(heuristicItem?.let { resolveRelativeFile(opfDir, it.href, cacheRoot) })
    }

    private fun extractFirstImageFromXhtml(xhtmlFile: File, cacheRoot: File): File? {
        return runCatching {
            val content = xhtmlFile.readText(Charsets.UTF_8)
            val xhtmlDir = xhtmlFile.parentFile ?: cacheRoot
            val candidates = sequence {
                IMG_SRC_REGEX.findAll(content).forEach { yield(it.groupValues[3]) }
                SVG_IMAGE_HREF_REGEX.findAll(content).forEach { yield(it.groupValues[3]) }
            }
            for (rawHref in candidates) {
                val trimmed = rawHref.trim()
                if (trimmed.isBlank() ||
                    trimmed.startsWith("data:", ignoreCase = true) ||
                    trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true)
                ) continue
                val resolved = resolveRelativeFile(xhtmlDir, trimmed, cacheRoot)
                if (resolved != null && resolved.exists() && resolved.isFile) {
                    return@runCatching resolved
                }
            }
            null
        }.getOrNull()
    }

    private fun isImageFilename(href: String): Boolean {
        val lower = href.substringBefore('#').substringBefore('?').lowercase(Locale.US)
        return lower.endsWith(".png") ||
            lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") ||
            lower.endsWith(".gif")
    }

    private fun isCoverSpineItem(
        item: OpfManifestItem,
        chapterFile: File,
        coverImageFileName: String?
    ): Boolean {
        if (item.id.contains("cover", ignoreCase = true) ||
            item.href.contains("cover", ignoreCase = true) ||
            item.properties.contains("cover", ignoreCase = true)
        ) {
            return true
        }
        if (coverImageFileName.isNullOrBlank()) return false
        return runCatching {
            val snippet = chapterFile.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(4096)
                val n = reader.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
            val referencesCoverImage = snippet.contains(coverImageFileName, ignoreCase = true) &&
                (snippet.contains("<img", ignoreCase = true) || snippet.contains("<image", ignoreCase = true))
            if (!referencesCoverImage) return@runCatching false
            val bodyOnly = sanitizeChapterHtml(snippet)
            val plainText = bodyOnly.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
            plainText.length <= 180
        }.getOrDefault(false)
    }

    private fun persistCoverImage(
        bookKey: String,
        sourceFile: File?
    ): String? {
        if (sourceFile == null || !sourceFile.exists() || sourceFile.length() == 0L ||
            sourceFile.length() > MAX_INLINE_IMAGE_BYTES
        ) {
            return null
        }

        val ext = sourceFile.extension.lowercase(Locale.US).ifBlank { "png" }
        val coversDir = File(context.filesDir, "epub_covers").apply { mkdirs() }
        val dest = File(coversDir, "${bookKey}_cover.$ext")
        if (!dest.exists() || dest.length() != sourceFile.length()) {
            sourceFile.copyTo(dest, overwrite = true)
        }
        return dest.absolutePath
    }

    private fun collectFallbackHtmlFiles(cacheRoot: File): List<EpubChapter> {
        return cacheRoot.walkTopDown()
            .filter {
                it.isFile && (
                    it.name.endsWith(".xhtml", ignoreCase = true) ||
                        it.name.endsWith(".html", ignoreCase = true) ||
                        it.name.endsWith(".htm", ignoreCase = true)
                    )
            }
            .sortedBy { it.path }
            .mapIndexed { idx, file ->
                EpubChapter(
                    index = idx,
                    title = extractHtmlTitle(file) ?: "Chapter ${idx + 1}",
                    href = file.relativeTo(cacheRoot).path.replace('\\', '/'),
                    localFilePath = file.absolutePath
                )
            }
            .toList()
    }

    private fun extractHtmlTitle(file: File): String? {
        return runCatching {
            val snippet = file.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(2048)
                val n = reader.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
            val h1 = Regex("<h[12][^>]*>([\\s\\S]*?)</h[12]>", RegexOption.IGNORE_CASE).find(snippet)
                ?.groupValues?.getOrNull(1)
                ?.replace(Regex("<[^>]+>"), "")
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
            if (!h1.isNullOrBlank()) return h1.take(64)

            val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(snippet)
                ?.groupValues?.getOrNull(1)
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
            title?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }?.take(64)
        }.getOrNull()
    }

    private fun readElementText(parser: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(parser.text)
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return sb.toString()
    }

    private fun sanitizeChapterHtml(raw: String): String {
        val bodyMatch = Regex("<body[^>]*>([\\s\\S]*?)</body>", RegexOption.IGNORE_CASE).find(raw)
        val body = bodyMatch?.groupValues?.getOrNull(1) ?: raw
        return body
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<iframe[\\s\\S]*?</iframe>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<object[\\s\\S]*?</object>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\son[a-z]+\\s*=\\s*\"[^\"]*\"", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\son[a-z]+\\s*=\\s*'[^']*'", RegexOption.IGNORE_CASE), "")
    }

    private fun inlineLocalImages(bodyHtml: String, chapterDir: File?): String {
        if (chapterDir == null) return bodyHtml
        fun replaceMatch(match: MatchResult): String {
            val prefix = match.groupValues[1]
            val quote = match.groupValues[2]
            val src = match.groupValues[3]
            if (src.startsWith("data:", ignoreCase = true) ||
                src.startsWith("http://", ignoreCase = true) ||
                src.startsWith("https://", ignoreCase = true)
            ) {
                return match.value
            }
            val imgFile = resolveRelativeFile(chapterDir, decodeHref(src))
            return if (imgFile != null && imgFile.exists() && imgFile.length() in 1..MAX_INLINE_IMAGE_BYTES) {
                val mime = guessImageMime(imgFile.name)
                val b64 = Base64.encodeToString(imgFile.readBytes(), Base64.NO_WRAP)
                "${prefix}${quote}data:${mime};base64,${b64}${quote}"
            } else {
                match.value
            }
        }
        val withImg = IMG_SRC_REGEX.replace(bodyHtml, ::replaceMatch)
        return SVG_IMAGE_HREF_REGEX.replace(withImg, ::replaceMatch)
    }

    private fun wrapChapterWithComfortCss(
        bodyHtml: String,
        comfort: ReaderComfortSettings,
        isCoverPage: Boolean = false
    ): String {
        val (bgHex, fgHex, accentHex, subtleBgHex, borderHex) = when (comfort.paperTheme) {
            ReaderPaperTheme.LIGHT -> listOf("#FCFBF8", "#1A1E21", "#145369", "#F1EFE9", "#DDD8CE")
            ReaderPaperTheme.SEPIA -> listOf("#F5ECD9", "#3B2F21", "#8C4A27", "#EADCC1", "#D4C2A3")
            ReaderPaperTheme.DARK -> listOf("#16191D", "#E4E7EB", "#7CD0E6", "#20252B", "#313840")
            ReaderPaperTheme.PURE_BLACK -> listOf("#000000", "#EAECEF", "#7CD0E6", "#111316", "#23272D")
        }
        val fontFamilyCss = when (comfort.epubFontFamily) {
            ReaderFontFamily.SERIF -> "Georgia, \"Palatino Linotype\", \"Book Antiqua\", Cambria, serif"
            ReaderFontFamily.SANS -> "-apple-system, BlinkMacSystemFont, \"Segoe UI\", Roboto, sans-serif"
        }
        val fontSizePx = comfort.fontSizeSp.coerceIn(13f, 28f)
        val lineHeight = comfort.lineHeightMultiplier.coerceIn(1.2f, 2.2f)
        val articlePadding = if (isCoverPage) "64px 16px 84px 16px" else "72px 22px 110px 22px"

        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=3.0, user-scalable=yes" />
              <style>
                * { box-sizing: border-box; }
                html, body {
                  margin: 0;
                  padding: 0;
                  background-color: $bgHex !important;
                  color: $fgHex !important;
                  font-family: $fontFamilyCss !important;
                  font-size: ${fontSizePx}px !important;
                  line-height: $lineHeight !important;
                  -webkit-font-smoothing: antialiased;
                }
                article {
                  max-width: 680px;
                  margin: 0 auto;
                  padding: $articlePadding;
                  word-wrap: break-word;
                  overflow-wrap: break-word;
                }
                .leafpress-cover-wrap {
                  min-height: 82vh;
                  display: flex;
                  flex-direction: column;
                  align-items: center;
                  justify-content: center;
                  background-color: $bgHex;
                }
                .leafpress-cover-wrap img,
                .leafpress-cover-wrap svg,
                .leafpress-cover-img {
                  max-width: 92% !important;
                  max-height: 75vh !important;
                  width: auto !important;
                  height: auto !important;
                  object-fit: contain;
                  border-radius: 10px !important;
                  box-shadow: 0 10px 28px rgba(0,0,0,0.22);
                  margin: 0 auto !important;
                  display: block;
                }
                h1, h2, h3, h4 {
                  color: $accentHex !important;
                  line-height: 1.28;
                  margin-top: 1.4em;
                  margin-bottom: 0.55em;
                  font-weight: 700;
                }
                h1 { font-size: 1.65em; margin-top: 0.2em; }
                h2 { font-size: 1.35em; }
                p {
                  margin: 0 0 1.05em 0;
                  text-align: left;
                }
                blockquote {
                  margin: 1.1em 0;
                  padding: 10px 16px;
                  border-left: 3px solid $accentHex;
                  background-color: $subtleBgHex;
                  border-radius: 0 10px 10px 0;
                  font-style: italic;
                }
                img, svg {
                  max-width: 100% !important;
                  height: auto !important;
                  display: block;
                  margin: 1.1em auto;
                  border-radius: 8px;
                }
                hr {
                  border: 0;
                  border-top: 1px solid $borderHex;
                  margin: 1.6em 0;
                }
                a, a:link {
                  color: $accentHex !important;
                  text-decoration: underline !important;
                }
                pre, code {
                  background-color: $subtleBgHex;
                  border-radius: 6px;
                  padding: 2px 5px;
                  font-family: monospace;
                }
                table {
                  width: 100%;
                  border-collapse: collapse;
                  margin: 1em 0;
                }
                th, td {
                  border: 1px solid $borderHex;
                  padding: 8px 10px;
                }
              </style>
            </head>
            <body>
              <article>
                $bodyHtml
              </article>
            </body>
            </html>
        """.trimIndent()
    }

    private fun resolveRelativeFile(
        baseDir: File,
        relativeHref: String,
        cacheRoot: File? = null
    ): File? {
        val clean = decodeHref(relativeHref.substringBefore('#').substringBefore('?')).trim()
        if (clean.isBlank()) return null
        return runCatching {
            val candidate = File(baseDir, clean).canonicalFile
            if (cacheRoot != null) {
                val rootPath = cacheRoot.canonicalPath
                if (candidate.path != rootPath && !candidate.path.startsWith(rootPath + File.separator)) {
                    return@runCatching null
                }
            }
            if (candidate.exists() && candidate.isFile) candidate else null
        }.getOrNull()
    }

    private fun findFileIgnoreCase(root: File, relativePath: String): File? {
        val direct = File(root, relativePath)
        if (direct.exists()) return direct
        return root.walkTopDown().firstOrNull {
            it.isFile && it.relativeTo(root).path.replace('\\', '/').equals(relativePath, ignoreCase = true)
        }
    }

    private fun findFirstFileByExtension(root: File, ext: String): File? {
        return root.walkTopDown().firstOrNull {
            it.isFile && it.name.lowercase(Locale.US).endsWith(ext)
        }
    }

    private fun sanitizeZipPath(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val norm = raw.replace('\\', '/')
        if (norm.startsWith("/")) return null
        val parts = norm.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun decodeHref(href: String): String {
        return runCatching { URLDecoder.decode(href, "UTF-8") }.getOrDefault(href)
    }

    private fun guessImageMime(name: String): String {
        val lower = name.lowercase(Locale.US)
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".svg") -> "image/svg+xml"
            else -> "image/jpeg"
        }
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private val IMG_SRC_REGEX = Regex("(<img[^>]*\\ssrc\\s*=\\s*)([\"'])([^\"']+)\\2", RegexOption.IGNORE_CASE)
    private val SVG_IMAGE_HREF_REGEX = Regex("(<image[^>]*\\s(?:xlink:)?href\\s*=\\s*)([\"'])([^\"']+)\\2", RegexOption.IGNORE_CASE)
}
