package com.example.ui.pdf

import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.pdf.PdfManipulationEngine
import com.example.data.pdf.PdfPageMetadata
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.domain.model.AnnotationTool
import com.example.domain.model.DocumentAnnotations
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.StrokeAnnotation
import com.example.domain.model.TextNoteAnnotation
import com.example.ui.theme.HighlightYellow
import com.example.ui.theme.InkCrimson
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class PdfViewerUiState(
    val docKey: String = "",
    val uriString: String = "",
    val displayName: String = "",
    val pages: List<PdfPageMetadata> = emptyList(),
    val documentVersion: Int = 1,
    val currentPageIndex: Int = 0,
    val isDarkReadingMode: Boolean = false,
    val isEditMode: Boolean = false,
    val activeTool: AnnotationTool = AnnotationTool.NONE,
    val inkColorArgb: Long = InkCrimson.toArgb().toLong() and 0xFFFFFFFFL,
    val inkWidthFraction: Float = 0.006f,
    val highlightColorArgb: Long = HighlightYellow.toArgb().toLong() and 0xFFFFFFFFL,
    val highlightWidthFraction: Float = 0.032f,
    val annotations: DocumentAnnotations = DocumentAnnotations(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasUnsavedChanges: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val renderUriString: String = "",
    val requiresPassword: Boolean = false,
    val isUnlocking: Boolean = false,
    val passwordError: String? = null,
    val activePassword: String = ""
) {
    val effectiveRenderUriString: String
        get() = renderUriString.ifBlank { uriString }
}

class PdfViewerViewModel(
    private val initialUriString: String,
    private val initialDisplayName: String,
    private val renderEngine: PdfRenderEngine,
    private val manipulationEngine: PdfManipulationEngine,
    private val repository: DocumentRepository
) : ViewModel() {

    private val docKey = initialUriString.hashCode().toString()
    private val undoStack = ArrayDeque<DocumentAnnotations>()
    private val redoStack = ArrayDeque<DocumentAnnotations>()
    private var encryptedTempFile: File? = null
    private var unlockedTempFile: File? = null

    private val _uiState = MutableStateFlow(
        PdfViewerUiState(
            docKey = docKey,
            uriString = initialUriString,
            displayName = initialDisplayName,
            renderUriString = initialUriString
        )
    )
    val uiState: StateFlow<PdfViewerUiState> = _uiState.asStateFlow()

    init {
        reloadDocument(forceClearCache = false)
    }

    fun reloadDocument(
        newUriString: String = _uiState.value.uriString,
        newDisplayName: String = _uiState.value.displayName,
        forceClearCache: Boolean = true
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    requiresPassword = false,
                    passwordError = null
                )
            }
            try {
                if (forceClearCache) {
                    renderEngine.evictDocument(docKey)
                }
                val pages = renderEngine.loadDocumentMetadata(newUriString)
                if (pages.isEmpty()) {
                    // Check whether the PDF is password-protected via PdfRenderer SecurityException or native bridge
                    val tempFile = encryptedTempFile?.takeIf { it.exists() }
                        ?: renderEngine.copyUriToTempPdf(newUriString, prefix = "enc_")?.also {
                            encryptedTempFile = it
                        }
                    val needsPasswordNative = if (tempFile != null && PdfNativeBridge.isAvailable) {
                        PdfNativeBridge.checkPdfEncryption(tempFile).requiresPassword
                    } else {
                        false
                    }
                    val needsPasswordRenderer = renderEngine.isPdfPasswordProtected(newUriString)

                    if (needsPasswordNative || needsPasswordRenderer) {
                        _uiState.update { state ->
                            state.copy(
                                uriString = newUriString,
                                displayName = newDisplayName,
                                isLoading = false,
                                requiresPassword = true,
                                passwordError = null
                            )
                        }
                        return@launch
                    }
                }

                val nextVersion = if (forceClearCache) _uiState.value.documentVersion + 1 else _uiState.value.documentVersion
                _uiState.update { state ->
                    state.copy(
                        uriString = newUriString,
                        renderUriString = newUriString,
                        displayName = newDisplayName,
                        pages = pages,
                        documentVersion = nextVersion,
                        currentPageIndex = state.currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
                        isLoading = false,
                        requiresPassword = false,
                        passwordError = null
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Unable to open PDF document."
                    )
                }
            }
        }
    }

    fun submitPassword(password: String) {
        if (password.isEmpty() || _uiState.value.isUnlocking) return
        viewModelScope.launch {
            _uiState.update { it.copy(isUnlocking = true, passwordError = null) }
            try {
                if (!PdfNativeBridge.isAvailable) {
                    _uiState.update {
                        it.copy(
                            isUnlocking = false,
                            passwordError = "Native PDF engine is not bundled in this build."
                        )
                    }
                    return@launch
                }
                val encFile = encryptedTempFile?.takeIf { it.exists() }
                    ?: renderEngine.copyUriToTempPdf(_uiState.value.uriString, prefix = "enc_")?.also {
                        encryptedTempFile = it
                    }
                if (encFile == null) {
                    _uiState.update {
                        it.copy(
                            isUnlocking = false,
                            passwordError = "Could not read encrypted PDF file."
                        )
                    }
                    return@launch
                }

                val outFile = File.createTempFile("unlocked_", ".pdf", renderEngine.unlockedTempDir())
                val unlockResult = PdfNativeBridge.unlockPdf(encFile, password, outFile)
                if (!unlockResult.ok) {
                    outFile.delete()
                    val msg = if (unlockResult.wrongPassword) {
                        "Incorrect password. Try again."
                    } else {
                        unlockResult.error ?: "Unable to unlock PDF."
                    }
                    _uiState.update {
                        it.copy(
                            isUnlocking = false,
                            passwordError = msg
                        )
                    }
                    return@launch
                }

                unlockedTempFile?.delete()
                unlockedTempFile = outFile
                val unlockedUri = Uri.fromFile(outFile).toString()
                renderEngine.evictDocument(docKey)
                val pages = renderEngine.loadDocumentMetadata(unlockedUri)
                if (pages.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isUnlocking = false,
                            passwordError = "Unlocked PDF could not be rendered."
                        )
                    }
                    return@launch
                }

                _uiState.update { state ->
                    state.copy(
                        renderUriString = unlockedUri,
                        pages = pages,
                        documentVersion = state.documentVersion + 1,
                        currentPageIndex = state.currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
                        isLoading = false,
                        isUnlocking = false,
                        requiresPassword = false,
                        passwordError = null,
                        errorMessage = null,
                        activePassword = password
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUnlocking = false,
                        passwordError = e.message ?: "Incorrect password. Try again."
                    )
                }
            }
        }
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val state = _uiState.value
        return renderEngine.renderPage(
            uriString = state.effectiveRenderUriString,
            docKey = state.docKey,
            docVersion = state.documentVersion,
            pageIndex = pageIndex,
            targetWidthPx = targetWidthPx
        )
    }

    suspend fun renderViewportTile(
        pageIndex: Int,
        tilePageRect: RectF,
        tileScale: Float,
        bitmapWidthPx: Int,
        bitmapHeightPx: Int
    ): com.example.data.pdf.PdfViewportTile? {
        val state = _uiState.value
        return renderEngine.renderViewportTile(
            uriString = state.effectiveRenderUriString,
            pageIndex = pageIndex,
            tilePageRect = tilePageRect,
            tileScale = tileScale,
            bitmapWidthPx = bitmapWidthPx,
            bitmapHeightPx = bitmapHeightPx
        )
    }

    suspend fun renderPyramidTile(
        pageIndex: Int,
        fullW: Int,
        fullH: Int,
        tileX: Int,
        tileY: Int,
        tileW: Int,
        tileH: Int
    ): Bitmap? {
        val state = _uiState.value
        return renderEngine.renderPyramidTile(
            uriString = state.effectiveRenderUriString,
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

    fun prefetchAdjacentPages(currentPage: Int, targetWidthPx: Int) {
        val state = _uiState.value
        if (state.pages.size <= 1) return
        renderEngine.prefetchAdjacentPages(
            scope = viewModelScope,
            uriString = state.effectiveRenderUriString,
            docKey = state.docKey,
            docVersion = state.documentVersion,
            currentPage = currentPage,
            pageCount = state.pages.size,
            targetWidthPx = targetWidthPx
        )
    }

    fun cancelPrefetch() {
        renderEngine.cancelPrefetch()
    }

    private fun cleanupTempFiles() {
        runCatching { unlockedTempFile?.delete() }
        unlockedTempFile = null
        runCatching { encryptedTempFile?.delete() }
        encryptedTempFile = null
    }

    override fun onCleared() {
        renderEngine.cancelPrefetch()
        renderEngine.evictDocument(docKey)
        cleanupTempFiles()
        super.onCleared()
    }

    fun updateCurrentPage(pageIndex: Int) {
        if (pageIndex != _uiState.value.currentPageIndex) {
            _uiState.update { it.copy(currentPageIndex = pageIndex) }
            val uri = _uiState.value.uriString
            viewModelScope.launch {
                repository.updateReadingProgress(uri, pageIndex)
            }
        }
    }

    fun toggleDarkReadingMode() {
        _uiState.update { it.copy(isDarkReadingMode = !it.isDarkReadingMode) }
    }

    fun setEditMode(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(
                isEditMode = enabled,
                activeTool = if (enabled) {
                    if (state.activeTool == AnnotationTool.NONE) AnnotationTool.HIGHLIGHT else state.activeTool
                } else {
                    AnnotationTool.NONE
                }
            )
        }
    }

    fun selectTool(tool: AnnotationTool) {
        _uiState.update { state ->
            val nextTool = if (state.activeTool == tool) AnnotationTool.NONE else tool
            state.copy(
                isEditMode = true,
                activeTool = nextTool
            )
        }
    }

    fun setInkColor(argb: Long) {
        _uiState.update { it.copy(inkColorArgb = argb) }
    }

    fun setInkWidth(fraction: Float) {
        _uiState.update { it.copy(inkWidthFraction = fraction.coerceIn(0.0025f, 0.020f)) }
    }

    fun setHighlightColor(argb: Long) {
        _uiState.update { it.copy(highlightColorArgb = argb) }
    }

    fun setHighlightWidth(fraction: Float) {
        _uiState.update { it.copy(highlightWidthFraction = fraction.coerceIn(0.014f, 0.060f)) }
    }

    fun addStroke(pageIndex: Int, points: List<NormalizedPoint>, isHighlighter: Boolean) {
        if (points.isEmpty()) return
        val state = _uiState.value
        val stroke = StrokeAnnotation(
            pageIndex = pageIndex,
            points = points,
            colorArgb = if (isHighlighter) state.highlightColorArgb else state.inkColorArgb,
            strokeWidthFraction = if (isHighlighter) state.highlightWidthFraction else state.inkWidthFraction,
            isHighlighter = isHighlighter
        )
        pushAnnotationsUpdate(
            state.annotations.copy(strokes = state.annotations.strokes + stroke)
        )
    }

    fun addTextNote(pageIndex: Int, x: Float, y: Float, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val state = _uiState.value
        val note = TextNoteAnnotation(
            pageIndex = pageIndex,
            x = x.coerceIn(0.04f, 0.90f),
            y = y.coerceIn(0.04f, 0.94f),
            text = trimmed,
            colorArgb = state.inkColorArgb
        )
        pushAnnotationsUpdate(
            state.annotations.copy(textNotes = state.annotations.textNotes + note)
        )
    }

    fun moveTextNote(noteId: String, newX: Float, newY: Float, recordUndo: Boolean) {
        val state = _uiState.value
        if (recordUndo) {
            undoStack.addLast(state.annotations)
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
        }
        val updatedNotes = state.annotations.textNotes.map { note ->
            if (note.id == noteId) {
                note.copy(
                    x = newX.coerceIn(0.02f, 0.92f),
                    y = newY.coerceIn(0.02f, 0.95f)
                )
            } else note
        }
        _uiState.update {
            it.copy(
                annotations = it.annotations.copy(textNotes = updatedNotes),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = true
            )
        }
    }

    fun deleteTextNote(noteId: String) {
        val state = _uiState.value
        pushAnnotationsUpdate(
            state.annotations.copy(
                textNotes = state.annotations.textNotes.filterNot { it.id == noteId }
            )
        )
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _uiState.value.annotations
        val previous = undoStack.removeLast()
        redoStack.addLast(current)
        _uiState.update {
            it.copy(
                annotations = previous,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = !previous.isEmpty
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _uiState.value.annotations
        val next = redoStack.removeLast()
        undoStack.addLast(current)
        _uiState.update {
            it.copy(
                annotations = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = !next.isEmpty
            )
        }
    }

    private fun pushAnnotationsUpdate(updated: DocumentAnnotations) {
        undoStack.addLast(_uiState.value.annotations)
        if (undoStack.size > 40) undoStack.removeFirst()
        redoStack.clear()
        _uiState.update {
            it.copy(
                annotations = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
                hasUnsavedChanges = !updated.isEmpty
            )
        }
    }

    /**
     * Single-tap Save:
     * 1. Burns annotations via PdfBox-Android on Dispatchers.IO.
     * 2. Increments documentVersion & evicts old LruCache entries.
     * 3. Pre-renders visible pages into LruCache before clearing pending overlay strokes so
     *    there is zero flicker and edits persist immediately on a single tap.
     */
    fun saveDocument(
        visibleRenderWidthPx: Int = 1080,
        onComplete: (() -> Unit)? = null
    ) {
        val state = _uiState.value
        if (!state.hasUnsavedChanges || state.isSaving) {
            onComplete?.invoke()
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null) }
            try {
                val saved = manipulationEngine.burnAnnotations(
                    sourceUriString = state.uriString,
                    targetUriString = state.uriString,
                    displayName = state.displayName,
                    annotations = state.annotations
                )
                repository.recordSavedPdf(saved)

                val nextVersion = state.documentVersion + 1
                renderEngine.evictDocument(state.docKey)

                // Pre-warm visible page & neighbors before clearing overlay annotations
                val pages = renderEngine.loadDocumentMetadata(saved.uriString)
                val curIdx = state.currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                val prewarmRange = (curIdx - 1).coerceAtLeast(0)..(curIdx + 1).coerceAtMost((pages.size - 1).coerceAtLeast(0))
                for (idx in prewarmRange) {
                    renderEngine.renderPage(
                        uriString = saved.uriString,
                        docKey = state.docKey,
                        docVersion = nextVersion,
                        pageIndex = idx,
                        targetWidthPx = visibleRenderWidthPx
                    )
                }

                undoStack.clear()
                redoStack.clear()
                _uiState.update {
                    it.copy(
                        uriString = saved.uriString,
                        displayName = saved.displayName,
                        pages = pages,
                        documentVersion = nextVersion,
                        annotations = DocumentAnnotations(),
                        canUndo = false,
                        canRedo = false,
                        hasUnsavedChanges = false,
                        isSaving = false,
                        statusMessage = "Saved edits to ${saved.displayName}"
                    )
                }
                onComplete?.invoke()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = "Save failed: ${e.message ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun saveAsCopy() {
        val state = _uiState.value
        if (state.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null) }
            try {
                val copy = manipulationEngine.saveAsCopy(
                    sourceUriString = state.uriString,
                    baseDisplayName = state.displayName,
                    annotations = state.annotations
                )
                repository.recordSavedPdf(copy)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        statusMessage = "Saved copy: ${copy.displayName}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = "Save as copy failed: ${e.message}"
                    )
                }
            }
        }
    }

    fun saveToDeviceUri(destinationUri: Uri) {
        val state = _uiState.value
        if (state.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, errorMessage = null) }
            try {
                val ok = manipulationEngine.exportToSafUri(
                    sourceUriString = state.uriString,
                    destinationUri = destinationUri,
                    annotations = state.annotations
                )
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        statusMessage = if (ok) "Exported PDF to device" else "Could not write to selected location"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = "Export failed: ${e.message}"
                    )
                }
            }
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    companion object {
        fun factory(
            uriString: String,
            displayName: String,
            renderEngine: PdfRenderEngine,
            manipulationEngine: PdfManipulationEngine,
            repository: DocumentRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return PdfViewerViewModel(
                    initialUriString = uriString,
                    initialDisplayName = displayName,
                    renderEngine = renderEngine,
                    manipulationEngine = manipulationEngine,
                    repository = repository
                ) as T
            }
        }
    }
}
