package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.epub.EpubParser
import com.example.data.local.BookAnnotationsDao
import com.example.data.local.RecentDocumentDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.pdf.PdfRenderEngine
import com.example.data.pdf.SavedPdfResult
import com.example.domain.model.BookBookmark
import com.example.domain.model.BookNoteHighlight
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

class DocumentRepository(
    private val context: Context,
    private val dao: RecentDocumentDao,
    private val annotationsDao: BookAnnotationsDao,
    private val demoGenerator: DemoDocumentGenerator,
    private val renderEngine: PdfRenderEngine,
    private val epubParser: EpubParser
) {
    companion object {
        private const val MAX_IMPORT_BYTES = 100L * 1024L * 1024L // 100 MB safety cap
        internal const val SAMPLE_PREFS_NAME = "leafpress_sample_seeding_prefs"
        internal const val KEY_HAS_SEEDED_DEFAULT_SAMPLES = "has_seeded_default_samples"
        internal const val KEY_DELETED_SAMPLE_IDS = "deleted_sample_ids"

        internal const val SAMPLE_ID_EPUB = "demo_epub"
        internal const val SAMPLE_ID_PDF = "demo_pdf"
        internal const val SAMPLE_ID_DOCX = "demo_docx"
        internal const val SAMPLE_ID_MD = "demo_md"

        internal val DEFAULT_SAMPLE_IDS = setOf(
            SAMPLE_ID_EPUB,
            SAMPLE_ID_PDF,
            SAMPLE_ID_DOCX,
            SAMPLE_ID_MD
        )
    }

    private val seedMutex = Mutex()
    private val samplePrefs by lazy {
        context.applicationContext.getSharedPreferences(SAMPLE_PREFS_NAME, Context.MODE_PRIVATE)
    }

    val recentDocuments: Flow<List<RecentDocument>> = dao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val books: Flow<List<RecentDocument>> = recentDocuments.map { list ->
        list.filter { it.type == DocumentType.PDF || it.type == DocumentType.EPUB }
    }

    fun observeBookmarks(documentUri: String): Flow<List<BookBookmark>> =
        annotationsDao.observeBookmarks(documentUri).map { list -> list.map { it.toDomain() } }

    fun observeNotes(documentUri: String): Flow<List<BookNoteHighlight>> =
        annotationsDao.observeNotes(documentUri).map { list -> list.map { it.toDomain() } }

    /**
     * Seeds the bundled default sample files (EPUB, PDF, DOCX, Markdown) strictly ONCE on first run.
     *
     * Safeguards:
     * 1. Persists `has_seeded_default_samples = true` immediately upon completion; never re-seeds
     *    just because the library/database becomes empty.
     * 2. Also checks `deleted_sample_ids` StringSet as a double safeguard so any deleted sample
     *    stays permanently gone across cold restarts and app updates.
     */
    suspend fun initializeDemoDocumentsIfNeeded() = withContext(Dispatchers.IO) {
        seedMutex.withLock {
            if (samplePrefs.getBoolean(KEY_HAS_SEEDED_DEFAULT_SAMPLES, false)) {
                return@withLock
            }

            val deletedIds = samplePrefs.getStringSet(KEY_DELETED_SAMPLE_IDS, emptySet()).orEmpty()
            val demos = demoGenerator.ensureDemoDocuments()
            val now = System.currentTimeMillis()

            if (SAMPLE_ID_EPUB !in deletedIds) {
                val epubUri = Uri.fromFile(demos.sampleEpub).toString()
                if (dao.getByUri(epubUri) == null) {
                    val meta = epubParser.inspectMetadata(epubUri, "The Craft of Offline Reading")
                    dao.upsert(
                        RecentDocument(
                            id = SAMPLE_ID_EPUB,
                            uriString = epubUri,
                            localFilePath = demos.sampleEpub.absolutePath,
                            displayName = meta.title ?: demos.sampleEpub.name,
                            type = DocumentType.EPUB,
                            pageCount = meta.chapterCount,
                            sizeBytes = demos.sampleEpub.length(),
                            lastOpenedMillis = now,
                            lastPageIndex = 0,
                            scrollFraction = 0f,
                            author = meta.author ?: "Leafpress Editions",
                            coverImagePath = meta.coverImagePath,
                            lastChapterTitle = if (meta.coverImagePath != null) "Cover" else "Chapter 1: Quiet Typography",
                            isFavorite = true,
                            isDemo = true
                        ).toEntity()
                    )
                }
            } else {
                demos.sampleEpub.delete()
            }

            if (SAMPLE_ID_PDF !in deletedIds) {
                val pdfUri = Uri.fromFile(demos.samplePdf).toString()
                if (dao.getByUri(pdfUri) == null) {
                    val pages = renderEngine.getPageCount(pdfUri).coerceAtLeast(4)
                    dao.upsert(
                        RecentDocument(
                            id = SAMPLE_ID_PDF,
                            uriString = pdfUri,
                            localFilePath = demos.samplePdf.absolutePath,
                            displayName = demos.samplePdf.name,
                            type = DocumentType.PDF,
                            pageCount = pages,
                            sizeBytes = demos.samplePdf.length(),
                            lastOpenedMillis = now - 1000L,
                            lastPageIndex = 0,
                            author = "Leafpress Studio",
                            isDemo = true
                        ).toEntity()
                    )
                }
            } else {
                demos.samplePdf.delete()
            }

            if (SAMPLE_ID_DOCX !in deletedIds) {
                val docxUri = Uri.fromFile(demos.sampleDocx).toString()
                if (dao.getByUri(docxUri) == null) {
                    dao.upsert(
                        RecentDocument(
                            id = SAMPLE_ID_DOCX,
                            uriString = docxUri,
                            localFilePath = demos.sampleDocx.absolutePath,
                            displayName = demos.sampleDocx.name,
                            type = DocumentType.DOCX,
                            pageCount = 1,
                            sizeBytes = demos.sampleDocx.length(),
                            lastOpenedMillis = now - 2000L,
                            lastPageIndex = 0,
                            isDemo = true
                        ).toEntity()
                    )
                }
            } else {
                demos.sampleDocx.delete()
            }

            if (SAMPLE_ID_MD !in deletedIds) {
                val mdUri = Uri.fromFile(demos.sampleMarkdown).toString()
                if (dao.getByUri(mdUri) == null) {
                    dao.upsert(
                        RecentDocument(
                            id = SAMPLE_ID_MD,
                            uriString = mdUri,
                            localFilePath = demos.sampleMarkdown.absolutePath,
                            displayName = demos.sampleMarkdown.name,
                            type = DocumentType.MARKDOWN,
                            pageCount = 1,
                            sizeBytes = demos.sampleMarkdown.length(),
                            lastOpenedMillis = now - 3000L,
                            lastPageIndex = 0,
                            isDemo = true
                        ).toEntity()
                    )
                }
            } else {
                demos.sampleMarkdown.delete()
            }

            // Persist synchronously on IO so even an immediate cold kill never re-seeds
            samplePrefs.edit()
                .putBoolean(KEY_HAS_SEEDED_DEFAULT_SAMPLES, true)
                .commit()
        }
    }

    fun detectDocumentType(uri: Uri, displayName: String, mimeHint: String? = null): DocumentType {
        val mime = (mimeHint ?: context.contentResolver.getType(uri)).orEmpty().lowercase(Locale.US)
        val nameLower = displayName.lowercase(Locale.US)
        return when {
            mime == "application/pdf" || nameLower.endsWith(".pdf") -> DocumentType.PDF
            mime.contains("wordprocessingml") || nameLower.endsWith(".docx") -> DocumentType.DOCX
            mime == "application/msword" || nameLower.endsWith(".doc") -> DocumentType.DOC
            mime == "application/rtf" || mime == "text/rtf" || nameLower.endsWith(".rtf") -> DocumentType.RTF
            mime == "application/vnd.oasis.opendocument.text" || nameLower.endsWith(".odt") -> DocumentType.ODT
            mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" || nameLower.endsWith(".xlsx") -> DocumentType.XLSX
            mime == "application/vnd.ms-excel.sheet.binary.macroenabled.12" || nameLower.endsWith(".xlsb") -> DocumentType.XLSB
            mime == "application/vnd.ms-excel" || nameLower.endsWith(".xls") -> DocumentType.XLS
            mime == "application/vnd.oasis.opendocument.spreadsheet" || nameLower.endsWith(".ods") -> DocumentType.ODS
            mime == "text/csv" || mime == "text/comma-separated-values" || mime == "application/csv" || nameLower.endsWith(".csv") -> DocumentType.CSV
            mime == "text/tab-separated-values" || nameLower.endsWith(".tsv") -> DocumentType.TSV
            mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" || nameLower.endsWith(".pptx") -> DocumentType.PPTX
            mime == "application/vnd.openxmlformats-officedocument.presentationml.template" || nameLower.endsWith(".potx") -> DocumentType.POTX
            mime == "application/vnd.openxmlformats-officedocument.presentationml.slideshow" || nameLower.endsWith(".ppsx") -> DocumentType.PPSX
            mime == "application/vnd.ms-powerpoint" || nameLower.endsWith(".ppt") || nameLower.endsWith(".pot") || nameLower.endsWith(".pps") -> DocumentType.PPT
            mime == "application/epub+zip" || nameLower.endsWith(".epub") -> DocumentType.EPUB
            mime == "text/markdown" || mime == "text/x-markdown" || nameLower.endsWith(".md") || nameLower.endsWith(".markdown") -> DocumentType.MARKDOWN
            mime == "text/html" || nameLower.endsWith(".html") || nameLower.endsWith(".htm") -> DocumentType.HTML
            mime.startsWith("text/") || nameLower.endsWith(".txt") -> DocumentType.TEXT
            else -> DocumentType.PDF
        }
    }

    suspend fun registerExternalUri(
        uri: Uri,
        forcedType: DocumentType? = null
    ): RecentDocument = withContext(Dispatchers.IO) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Non-persistable URI
            }
        }

        val (rawName, size) = queryDisplayNameAndSize(uri)
        val docType = forcedType ?: detectDocumentType(uri, rawName)

        val uriString = uri.toString()
        val existing = dao.getByUri(uriString)

        var displayName = rawName
        var author = existing?.author
        var coverPath = existing?.coverImagePath
        val pageCount = when (docType) {
            DocumentType.PDF -> renderEngine.getPageCount(uriString).coerceAtLeast(1)
            DocumentType.EPUB -> {
                val meta = epubParser.inspectMetadata(uriString, rawName.substringBeforeLast('.'))
                if (!meta.title.isNullOrBlank()) displayName = meta.title
                author = meta.author ?: author
                coverPath = meta.coverImagePath ?: coverPath
                meta.chapterCount
            }
            else -> 1
        }

        val doc = RecentDocument(
            id = existing?.id ?: UUID.randomUUID().toString(),
            uriString = uriString,
            localFilePath = if (uri.scheme == "file") uri.path else existing?.localFilePath,
            displayName = displayName,
            type = docType,
            pageCount = pageCount,
            sizeBytes = size,
            lastOpenedMillis = System.currentTimeMillis(),
            lastPageIndex = existing?.lastPageIndex ?: 0,
            scrollFraction = existing?.scrollFraction ?: 0f,
            author = author,
            coverImagePath = coverPath,
            lastChapterTitle = existing?.lastChapterTitle,
            isFavorite = existing?.isFavorite ?: false,
            isDemo = existing?.isDemo ?: false
        )
        dao.upsert(doc.toEntity())
        doc
    }

    /**
     * Copies a transient external content:// URI (e.g., from WhatsApp, Gmail, or Files) into
     * Leafpress's durable filesDir/imported/ directory so temporary permissions are never revoked.
     */
    suspend fun importExternalUriToInternalStorage(
        uri: Uri,
        mimeTypeHint: String? = null
    ): RecentDocument = withContext(Dispatchers.IO) {
        val (rawName, _) = queryDisplayNameAndSize(uri)
        val docType = detectDocumentType(uri, rawName, mimeTypeHint)
        val safeBase = sanitizeFilename(rawName, docType)

        val importedDir = File(context.filesDir, "imported").apply { mkdirs() }
        val uniqueName = resolveUniqueFilename(importedDir, safeBase)
        val destFile = File(importedDir, uniqueName)

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(16 * 1024)
                var copied = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    copied += read
                    if (copied > MAX_IMPORT_BYTES) {
                        destFile.delete()
                        throw IllegalArgumentException("File exceeds 100 MB import limit.")
                    }
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        } ?: throw IllegalStateException("Unable to read incoming document stream.")

        val localUri = Uri.fromFile(destFile).toString()
        var displayName = destFile.name
        var author: String? = null
        var coverPath: String? = null
        val pageCount = when (docType) {
            DocumentType.PDF -> renderEngine.getPageCount(localUri).coerceAtLeast(1)
            DocumentType.EPUB -> {
                val meta = epubParser.inspectMetadata(localUri, destFile.nameWithoutExtension)
                if (!meta.title.isNullOrBlank()) displayName = meta.title
                author = meta.author
                coverPath = meta.coverImagePath
                meta.chapterCount
            }
            else -> 1
        }

        val doc = RecentDocument(
            id = UUID.randomUUID().toString(),
            uriString = localUri,
            localFilePath = destFile.absolutePath,
            displayName = displayName,
            type = docType,
            pageCount = pageCount,
            sizeBytes = destFile.length(),
            lastOpenedMillis = System.currentTimeMillis(),
            lastPageIndex = 0,
            scrollFraction = 0f,
            author = author,
            coverImagePath = coverPath,
            isDemo = false
        )
        dao.upsert(doc.toEntity())
        doc
    }

    suspend fun recordSavedPdf(result: SavedPdfResult): RecentDocument = withContext(Dispatchers.IO) {
        val existing = dao.getByUri(result.uriString)
        val doc = RecentDocument(
            id = existing?.id ?: UUID.randomUUID().toString(),
            uriString = result.uriString,
            localFilePath = result.localFilePath,
            displayName = result.displayName,
            type = DocumentType.PDF,
            pageCount = result.pageCount.coerceAtLeast(1),
            sizeBytes = result.sizeBytes,
            lastOpenedMillis = System.currentTimeMillis(),
            lastPageIndex = existing?.lastPageIndex ?: 0,
            scrollFraction = existing?.scrollFraction ?: 0f,
            author = existing?.author,
            coverImagePath = existing?.coverImagePath,
            lastChapterTitle = existing?.lastChapterTitle,
            isFavorite = existing?.isFavorite ?: false,
            isDemo = existing?.isDemo ?: false
        )
        dao.upsert(doc.toEntity())
        doc
    }

    suspend fun updateReadingProgress(
        uriString: String,
        pageIndex: Int,
        scrollFraction: Float = 0f,
        chapterTitle: String? = null
    ) = withContext(Dispatchers.IO) {
        dao.updateReadingProgress(
            uriString = uriString,
            pageIndex = pageIndex.coerceAtLeast(0),
            scrollFraction = scrollFraction.coerceIn(0f, 1f),
            chapterTitle = chapterTitle,
            timestamp = System.currentTimeMillis()
        )
    }

    suspend fun updateBookMetadata(
        uriString: String,
        pageCount: Int,
        author: String?,
        coverImagePath: String?
    ) = withContext(Dispatchers.IO) {
        dao.updateBookMetadata(
            uriString = uriString,
            pageCount = pageCount.coerceAtLeast(1),
            author = author,
            coverImagePath = coverImagePath
        )
    }

    suspend fun toggleFavorite(id: String, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(id, isFavorite)
    }

    suspend fun getDocumentByUri(uriString: String): RecentDocument? = withContext(Dispatchers.IO) {
        dao.getByUri(uriString)?.toDomain()
    }

    suspend fun toggleBookmark(
        documentUri: String,
        unitIndex: Int,
        scrollFraction: Float = 0f,
        label: String,
        currentlyBookmarked: Boolean
    ) = withContext(Dispatchers.IO) {
        if (currentlyBookmarked) {
            annotationsDao.deleteBookmarksAtUnit(documentUri, unitIndex)
        } else {
            annotationsDao.upsertBookmark(
                BookBookmark(
                    documentUri = documentUri,
                    unitIndex = unitIndex,
                    scrollFraction = scrollFraction,
                    label = label
                ).toEntity()
            )
        }
    }

    suspend fun deleteBookmark(id: String) = withContext(Dispatchers.IO) {
        annotationsDao.deleteBookmark(id)
    }

    suspend fun addNoteHighlight(
        documentUri: String,
        unitIndex: Int,
        quotedText: String,
        noteText: String,
        colorArgb: Long
    ) = withContext(Dispatchers.IO) {
        annotationsDao.upsertNote(
            BookNoteHighlight(
                documentUri = documentUri,
                unitIndex = unitIndex,
                quotedText = quotedText.trim(),
                noteText = noteText.trim(),
                colorArgb = colorArgb
            ).toEntity()
        )
    }

    suspend fun deleteNoteHighlight(id: String) = withContext(Dispatchers.IO) {
        annotationsDao.deleteNote(id)
    }

    suspend fun touchDocument(doc: RecentDocument) = withContext(Dispatchers.IO) {
        dao.upsert(doc.copy(lastOpenedMillis = System.currentTimeMillis()).toEntity())
    }

    /**
     * Permanently removes a document/book from the Room database, cleans up its annotations and
     * cached bitmaps, records its ID in `deleted_sample_ids` if it is a default sample, and
     * deletes any local file copy owned by Leafpress internal storage.
     */
    suspend fun removeRecent(id: String) = withContext(Dispatchers.IO) {
        val existing = dao.getById(id)

        if (existing?.isDemo == true || id in DEFAULT_SAMPLE_IDS) {
            val updatedDeleted = samplePrefs
                .getStringSet(KEY_DELETED_SAMPLE_IDS, emptySet())
                .orEmpty()
                .toMutableSet()
            updatedDeleted.add(id)
            samplePrefs.edit()
                .putBoolean(KEY_HAS_SEEDED_DEFAULT_SAMPLES, true)
                .putStringSet(KEY_DELETED_SAMPLE_IDS, updatedDeleted)
                .commit()
        }

        dao.deleteById(id)

        if (existing != null) {
            annotationsDao.deleteAllBookmarksForDocument(existing.uriString)
            annotationsDao.deleteAllNotesForDocument(existing.uriString)
            renderEngine.evictDocument(existing.uriString.hashCode().toString())
            renderEngine.evictDocument("book_cover_${existing.id}")
            deleteOwnedLocalFileIfPresent(existing.localFilePath)
            val parsedUri = runCatching { Uri.parse(existing.uriString) }.getOrNull()
            if (parsedUri?.scheme == "file") {
                deleteOwnedLocalFileIfPresent(parsedUri.path)
            }
            deleteOwnedLocalFileIfPresent(existing.coverImagePath)
        }
    }

    /**
     * Deletes a file on disk ONLY when it resides inside Leafpress's private app storage
     * (`filesDir` or `cacheDir`), never touching external user storage.
     */
    private fun deleteOwnedLocalFileIfPresent(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val target = File(path).canonicalFile
            val appFilesRoot = context.filesDir.canonicalFile.path
            val appCacheRoot = context.cacheDir.canonicalFile.path
            val isOwned = target.path.startsWith("$appFilesRoot${File.separator}") ||
                target.path.startsWith("$appCacheRoot${File.separator}")
            if (isOwned && target.exists() && target.isFile) {
                target.delete()
            }
        }
    }

    fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") {
            val f = File(uri.path.orEmpty())
            return (f.name.ifBlank { "Document.pdf" }) to f.length()
        }
        var displayName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Document"
        var size = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: displayName
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return displayName to size
    }

    private fun sanitizeFilename(raw: String, type: DocumentType): String {
        val cleaned = raw.substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
            .trim()
            .ifBlank { "Imported_Document" }
        val expectedExt = when (type) {
            DocumentType.PDF -> ".pdf"
            DocumentType.DOC -> ".doc"
            DocumentType.DOCX -> ".docx"
            DocumentType.RTF -> ".rtf"
            DocumentType.ODT -> ".odt"
            DocumentType.XLSX -> ".xlsx"
            DocumentType.XLS -> ".xls"
            DocumentType.XLSB -> ".xlsb"
            DocumentType.ODS -> ".ods"
            DocumentType.CSV -> ".csv"
            DocumentType.TSV -> ".tsv"
            DocumentType.PPTX -> ".pptx"
            DocumentType.PPT -> ".ppt"
            DocumentType.POTX -> ".potx"
            DocumentType.PPSX -> ".ppsx"
            DocumentType.EPUB -> ".epub"
            DocumentType.MARKDOWN -> ".md"
            DocumentType.HTML -> ".html"
            DocumentType.TEXT -> ".txt"
        }
        return if (cleaned.contains('.')) cleaned else "$cleaned$expectedExt"
    }

    private fun resolveUniqueFilename(dir: File, desired: String): String {
        if (!File(dir, desired).exists()) return desired
        val dot = desired.lastIndexOf('.')
        val stem = if (dot > 0) desired.substring(0, dot) else desired
        val ext = if (dot > 0) desired.substring(dot) else ""
        return "${stem}_${System.currentTimeMillis() % 10000}$ext"
    }
}
