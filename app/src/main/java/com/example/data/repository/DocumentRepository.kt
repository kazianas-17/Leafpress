package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.local.RecentDocumentDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.pdf.PdfRenderEngine
import com.example.data.pdf.SavedPdfResult
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class DocumentRepository(
    private val context: Context,
    private val dao: RecentDocumentDao,
    private val demoGenerator: DemoDocumentGenerator,
    private val renderEngine: PdfRenderEngine
) {
    val recentDocuments: Flow<List<RecentDocument>> = dao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    suspend fun initializeDemoDocumentsIfNeeded() = withContext(Dispatchers.IO) {
        val demos = demoGenerator.ensureDemoDocuments()
        val pdfUri = Uri.fromFile(demos.samplePdf).toString()
        val docxUri = Uri.fromFile(demos.sampleDocx).toString()

        if (dao.getByUri(pdfUri) == null) {
            val pages = renderEngine.getPageCount(pdfUri).coerceAtLeast(4)
            dao.upsert(
                RecentDocument(
                    id = "demo_pdf",
                    uriString = pdfUri,
                    localFilePath = demos.samplePdf.absolutePath,
                    displayName = demos.samplePdf.name,
                    type = DocumentType.PDF,
                    pageCount = pages,
                    sizeBytes = demos.samplePdf.length(),
                    lastOpenedMillis = System.currentTimeMillis(),
                    isDemo = true
                ).toEntity()
            )
        }
        if (dao.getByUri(docxUri) == null) {
            dao.upsert(
                RecentDocument(
                    id = "demo_docx",
                    uriString = docxUri,
                    localFilePath = demos.sampleDocx.absolutePath,
                    displayName = demos.sampleDocx.name,
                    type = DocumentType.DOCX,
                    pageCount = 1,
                    sizeBytes = demos.sampleDocx.length(),
                    lastOpenedMillis = System.currentTimeMillis() - 1000L,
                    isDemo = true
                ).toEntity()
            )
        }
    }

    suspend fun registerExternalUri(
        uri: Uri,
        forcedType: DocumentType? = null
    ): RecentDocument = withContext(Dispatchers.IO) {
        // Persist SAF read/write permission when granted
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
                // Non-persistable URI (e.g., ACTION_VIEW from transient provider)
            }
        }

        val (name, size) = queryDisplayNameAndSize(uri)
        val mime = context.contentResolver.getType(uri).orEmpty()
        val docType = forcedType ?: when {
            mime.contains("wordprocessingml", ignoreCase = true) ||
                name.lowercase().endsWith(".docx") -> DocumentType.DOCX
            else -> DocumentType.PDF
        }

        val uriString = uri.toString()
        val existing = dao.getByUri(uriString)
        val pageCount = if (docType == DocumentType.PDF) {
            renderEngine.getPageCount(uriString).coerceAtLeast(1)
        } else 1

        val doc = RecentDocument(
            id = existing?.id ?: UUID.randomUUID().toString(),
            uriString = uriString,
            localFilePath = if (uri.scheme == "file") uri.path else existing?.localFilePath,
            displayName = name,
            type = docType,
            pageCount = pageCount,
            sizeBytes = size,
            lastOpenedMillis = System.currentTimeMillis(),
            isDemo = existing?.isDemo ?: false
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
            isDemo = existing?.isDemo ?: false
        )
        dao.upsert(doc.toEntity())
        doc
    }

    suspend fun touchDocument(doc: RecentDocument) = withContext(Dispatchers.IO) {
        dao.upsert(doc.copy(lastOpenedMillis = System.currentTimeMillis()).toEntity())
    }

    suspend fun removeRecent(id: String) = withContext(Dispatchers.IO) {
        dao.deleteById(id)
    }

    fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") {
            val f = File(uri.path.orEmpty())
            return (f.name.ifBlank { "Document.pdf" }) to f.length()
        }
        var displayName = "Document"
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
}
