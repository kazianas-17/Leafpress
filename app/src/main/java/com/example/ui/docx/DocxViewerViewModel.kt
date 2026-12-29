package com.example.ui.docx

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.docx.DocxEngine
import com.example.data.docx.DocxThemeTokens
import com.example.data.docx.UniversalDocumentHtmlConverter
import com.example.data.pdf.PdfPageMetadata
import com.example.data.pdf.PdfRenderEngine
import com.example.data.pdf.PdfViewportTile
import com.example.data.pdf.SavedPdfResult
import com.example.data.repository.DocumentRepository
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import com.example.domain.model.isWordFamily
import com.leafpress.app.engine.WordDocumentConverter
import com.leafpress.app.engine.WordNativeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class DocxViewerUiState(
    val uriString: String = "",
    val displayName: String = "",
    val documentType: DocumentType = DocumentType.DOCX,
    val rawBodyHtml: String = "",
    val styledHtml: String = "",
    val isLoading: Boolean = true,
    val loadingMessage: String = "Rendering document layout...",
    val isExporting: Boolean = false,
    val exportedPdf: RecentDocument? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val nativeErrorMessage: String? = null,
    val isNativeErrorBannerVisible: Boolean = false,
    val isUsingPdfMode: Boolean = false,
    val cachedPdfFile: File? = null,
    val cachedPdfUriString: String? = null,
    val pdfDocKey: String = "",
    val pdfPages: List<PdfPageMetadata> = emptyList(),
    val canFallbackToHtml: Boolean = false,
    val bijoyMode: String = "auto",
    val conversionGeneration: Int = 0
)

class DocxViewerViewModel(
    private val appContext: Context,
    private val initialUriString: String,
    private val initialDisplayName: String,
    private val documentType: DocumentType,
    private val docxEngine: DocxEngine,
    private val universalConverter: UniversalDocumentHtmlConverter,
    private val renderEngine: PdfRenderEngine,
    private val repository: DocumentRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DocxViewerUiState(
            uriString = initialUriString,
            displayName = initialDisplayName,
            documentType = documentType,
            canFallbackToHtml = documentType == DocumentType.DOCX
        )
    )
    val uiState: StateFlow<DocxViewerUiState> = _uiState.asStateFlow()

    private var hasLoadedOnce = false

    fun loadWithTheme(tokens: DocxThemeTokens) {
        val current = _uiState.value
        if (hasLoadedOnce) {
            if (!current.isUsingPdfMode && current.rawBodyHtml.isNotEmpty()) {
                val restyled = docxEngine.buildStyledHtml(current.rawBodyHtml, tokens)
                _uiState.update { it.copy(styledHtml = restyled) }
            }
            return
        }
        hasLoadedOnce = true
        loadDocumentInternal(tokens)
    }

    fun retryNativeConversion(tokens: DocxThemeTokens) {
        hasLoadedOnce = true
        loadDocumentInternal(tokens)
    }

    fun setBijoyMode(mode: String, tokens: DocxThemeTokens) {
        val normalized = when (mode.lowercase()) {
            "force", "off", "auto" -> mode.lowercase()
            else -> "auto"
        }
        val current = _uiState.value
        if (current.bijoyMode == normalized && current.isUsingPdfMode) return
        val nextGen = current.conversionGeneration + 1
        _uiState.update {
            it.copy(
                bijoyMode = normalized,
                conversionGeneration = nextGen,
                loadingMessage = when (normalized) {
                    "force" -> "Converting Bijoy Bangla to Unicode…"
                    "off" -> "Rendering original encoding…"
                    else -> "Re-rendering with Auto-detect…"
                }
            )
        }
        hasLoadedOnce = true
        loadDocumentInternal(tokens, bijoyMode = normalized, generation = nextGen)
    }

    private fun loadDocumentInternal(
        tokens: DocxThemeTokens,
        bijoyMode: String = _uiState.value.bijoyMode,
        generation: Int = _uiState.value.conversionGeneration
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    loadingMessage = if (generation == 0) {
                        "Rendering document layout..."
                    } else {
                        it.loadingMessage
                    },
                    errorMessage = null,
                    nativeErrorMessage = null,
                    isNativeErrorBannerVisible = false
                )
            }

            if (documentType.isWordFamily) {
                if (WordNativeBridge.isAvailable) {
                    val result = WordDocumentConverter.convertToCachedPdf(
                        context = appContext,
                        uri = Uri.parse(initialUriString),
                        displayName = initialDisplayName,
                        bijoyMode = bijoyMode
                    )
                    val pdfFile = result.getOrNull()
                    if (pdfFile != null && pdfFile.exists() && pdfFile.length() > 0L) {
                        try {
                            val pdfUriStr = Uri.fromFile(pdfFile).toString()
                            val pages = renderEngine.loadDocumentMetadata(pdfUriStr)
                            val newDocKey = "word_${pdfFile.name}_${bijoyMode}_g$generation"
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    isUsingPdfMode = true,
                                    cachedPdfFile = pdfFile,
                                    cachedPdfUriString = pdfUriStr,
                                    pdfDocKey = newDocKey,
                                    pdfPages = pages,
                                    bijoyMode = bijoyMode,
                                    conversionGeneration = generation,
                                    errorMessage = null,
                                    nativeErrorMessage = null,
                                    isNativeErrorBannerVisible = false
                                )
                            }
                            return@launch
                        } catch (e: Exception) {
                            val exactErr = e.message?.takeIf { it.isNotBlank() }
                                ?: "Could not open converted PDF layout."
                            handleNativeFailure(exactErr, tokens)
                            return@launch
                        }
                    } else {
                        val exactErr = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                            ?: "WordCraft PDF conversion failed."
                        handleNativeFailure(exactErr, tokens)
                        return@launch
                    }
                } else {
                    handleNativeFailure(
                        nativeError = "Native Word engine is not bundled in this build.",
                        tokens = tokens
                    )
                    return@launch
                }
            }

            loadHtmlFallback(tokens, nativeError = null)
        }
    }

    private suspend fun handleNativeFailure(nativeError: String, tokens: DocxThemeTokens) {
        if (documentType == DocumentType.DOCX) {
            loadHtmlFallback(tokens, nativeError = nativeError)
        } else {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isUsingPdfMode = false,
                    errorMessage = nativeError,
                    nativeErrorMessage = nativeError,
                    isNativeErrorBannerVisible = true,
                    statusMessage = nativeError
                )
            }
        }
    }

    private suspend fun loadHtmlFallback(tokens: DocxThemeTokens, nativeError: String?) {
        try {
            val converted = universalConverter.convertToHtml(
                uriString = initialUriString,
                displayName = initialDisplayName,
                type = documentType,
                tokens = tokens
            )
            _uiState.update {
                it.copy(
                    rawBodyHtml = converted.bodyHtml,
                    styledHtml = converted.styledDocumentHtml,
                    isLoading = false,
                    isUsingPdfMode = false,
                    errorMessage = null,
                    nativeErrorMessage = nativeError,
                    isNativeErrorBannerVisible = nativeError != null,
                    statusMessage = nativeError
                )
            }
        } catch (e: Exception) {
            val fallbackErr = "Could not open ${documentType.name}: ${e.message ?: "Unknown error"}"
            val combinedErr = if (nativeError != null) "$nativeError\n$fallbackErr" else fallbackErr
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isUsingPdfMode = false,
                    errorMessage = combinedErr,
                    nativeErrorMessage = nativeError,
                    isNativeErrorBannerVisible = nativeError != null,
                    statusMessage = nativeError ?: fallbackErr
                )
            }
        }
    }

    suspend fun renderPdfPage(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val state = _uiState.value
        val uri = state.cachedPdfUriString ?: return null
        return renderEngine.renderPage(
            uriString = uri,
            docKey = state.pdfDocKey,
            docVersion = state.conversionGeneration + 1,
            pageIndex = pageIndex,
            targetWidthPx = targetWidthPx
        )
    }

    suspend fun renderPdfViewportTile(
        pageIndex: Int,
        tilePageRect: RectF,
        tileScale: Float,
        bitmapWidthPx: Int,
        bitmapHeightPx: Int
    ): PdfViewportTile? {
        val uri = _uiState.value.cachedPdfUriString ?: return null
        return renderEngine.renderViewportTile(
            uriString = uri,
            pageIndex = pageIndex,
            tilePageRect = tilePageRect,
            tileScale = tileScale,
            bitmapWidthPx = bitmapWidthPx,
            bitmapHeightPx = bitmapHeightPx
        )
    }

    suspend fun renderPdfPyramidTile(
        pageIndex: Int,
        fullW: Int,
        fullH: Int,
        tileX: Int,
        tileY: Int,
        tileW: Int,
        tileH: Int
    ): Bitmap? {
        val uri = _uiState.value.cachedPdfUriString ?: return null
        return renderEngine.renderPyramidTile(
            uriString = uri,
            pageIndex = pageIndex,
            fullW = fullW,
            fullH = fullH,
            tileX = tileX,
            tileY = tileY,
            tileW = tileW,
            tileH = tileH
        )
    }

    fun releaseTileBitmap(bitmap: Bitmap) {
        renderEngine.releaseTileBitmap(bitmap)
    }

    fun prefetchAdjacentPages(scope: CoroutineScope, currentPage: Int, targetWidthPx: Int) {
        val state = _uiState.value
        val uri = state.cachedPdfUriString ?: return
        renderEngine.prefetchAdjacentPages(
            scope = scope,
            uriString = uri,
            docKey = state.pdfDocKey,
            docVersion = state.conversionGeneration + 1,
            currentPage = currentPage,
            pageCount = state.pdfPages.size,
            targetWidthPx = targetWidthPx
        )
    }

    fun exportToPdf(destinationSafUri: Uri? = null) {
        val state = _uiState.value
        if (state.isExporting) return

        val cachedPdf = state.cachedPdfFile
        if (state.isUsingPdfMode && cachedPdf != null && cachedPdf.exists() && cachedPdf.length() > 0L) {
            exportCachedPdfDirectly(cachedPdf, state, destinationSafUri)
            return
        }

        if (state.rawBodyHtml.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, statusMessage = null) }
            try {
                val saved = docxEngine.exportHtmlToPdf(
                    bodyHtml = state.rawBodyHtml,
                    documentTitle = state.displayName,
                    destinationSafUri = destinationSafUri
                )
                val doc = repository.recordSavedPdf(saved)
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportedPdf = doc,
                        statusMessage = "Exported ${saved.displayName} (${saved.pageCount} pages)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isExporting = false, statusMessage = "PDF export failed: ${e.message}")
                }
            }
        }
    }

    private fun exportCachedPdfDirectly(
        cachedPdf: File,
        state: DocxViewerUiState,
        destinationSafUri: Uri?
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, statusMessage = null) }
            try {
                val pageCount = state.pdfPages.size.coerceAtLeast(1)
                val cleanStem = state.displayName
                    .substringBeforeLast('.')
                    .replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
                    .trim()
                    .ifBlank { "Document" }

                if (destinationSafUri != null) {
                    withContext(Dispatchers.IO) {
                        appContext.contentResolver.openOutputStream(destinationSafUri, "wt")?.use { out ->
                            FileInputStream(cachedPdf).use { input ->
                                input.copyTo(out)
                            }
                            out.flush()
                        } ?: throw IllegalStateException("Could not open destination file stream.")
                    }
                    _uiState.update {
                        it.copy(
                            isExporting = false,
                            statusMessage = "Saved $cleanStem.pdf ($pageCount pages)"
                        )
                    }
                } else {
                    val savedResult = withContext(Dispatchers.IO) {
                        val exportsDir = File(appContext.filesDir, "folio_exports").apply { mkdirs() }
                        val candidateName = "$cleanStem.pdf"
                        val outFile = if (File(exportsDir, candidateName).exists()) {
                            File(exportsDir, "${cleanStem}_${System.currentTimeMillis() % 10000}.pdf")
                        } else {
                            File(exportsDir, candidateName)
                        }
                        FileInputStream(cachedPdf).use { input ->
                            FileOutputStream(outFile).use { out ->
                                input.copyTo(out)
                                out.flush()
                            }
                        }
                        SavedPdfResult(
                            uriString = Uri.fromFile(outFile).toString(),
                            localFilePath = outFile.absolutePath,
                            displayName = outFile.name,
                            pageCount = pageCount,
                            sizeBytes = outFile.length()
                        )
                    }
                    val doc = repository.recordSavedPdf(savedResult)
                    _uiState.update {
                        it.copy(
                            isExporting = false,
                            exportedPdf = doc,
                            statusMessage = "Exported ${savedResult.displayName} ($pageCount pages)"
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        statusMessage = "PDF export failed: ${e.message ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun dismissNativeErrorBanner() {
        _uiState.update { it.copy(isNativeErrorBannerVisible = false) }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null, exportedPdf = null) }
    }

    companion object {
        fun factory(
            appContext: Context,
            uriString: String,
            displayName: String,
            documentType: DocumentType,
            docxEngine: DocxEngine,
            universalConverter: UniversalDocumentHtmlConverter,
            renderEngine: PdfRenderEngine,
            repository: DocumentRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DocxViewerViewModel(
                    appContext = appContext.applicationContext,
                    initialUriString = uriString,
                    initialDisplayName = displayName,
                    documentType = documentType,
                    docxEngine = docxEngine,
                    universalConverter = universalConverter,
                    renderEngine = renderEngine,
                    repository = repository
                ) as T
            }
        }
    }
}
