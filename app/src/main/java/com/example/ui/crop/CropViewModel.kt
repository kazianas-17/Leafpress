package com.example.ui.crop

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.pdf.PdfManipulationEngine
import com.example.data.pdf.PdfPageMetadata
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.domain.model.CropPreset
import com.example.domain.model.CropScope
import com.example.domain.model.NormalizedCropRect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CropUiState(
    val docKey: String = "",
    val uriString: String = "",
    val displayName: String = "",
    val pages: List<PdfPageMetadata> = emptyList(),
    val currentPageIndex: Int = 0,
    val documentVersion: Int = 1,
    val previewBitmap: Bitmap? = null,
    val cropRect: NormalizedCropRect = NormalizedCropRect(),
    val selectedPreset: CropPreset? = CropPreset.FULL_PAGE,
    val scope: CropScope = CropScope.CURRENT_PAGE,
    val hasUnsavedChanges: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val statusMessage: String? = null
)

class CropViewModel(
    initialUriString: String,
    initialDisplayName: String,
    initialPageIndex: Int,
    private val renderEngine: PdfRenderEngine,
    private val manipulationEngine: PdfManipulationEngine,
    private val repository: DocumentRepository
) : ViewModel() {

    private val docKey = initialUriString.hashCode().toString()

    private val _uiState = MutableStateFlow(
        CropUiState(
            docKey = docKey,
            uriString = initialUriString,
            displayName = initialDisplayName,
            currentPageIndex = initialPageIndex.coerceAtLeast(0)
        )
    )
    val uiState: StateFlow<CropUiState> = _uiState.asStateFlow()

    init {
        loadDocumentAndPreview(forceRefresh = false)
    }

    private fun loadDocumentAndPreview(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val state = _uiState.value
                if (forceRefresh) {
                    renderEngine.evictDocument(state.docKey)
                }
                val pages = renderEngine.loadDocumentMetadata(state.uriString)
                val validIdx = state.currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                val nextVer = if (forceRefresh) state.documentVersion + 1 else state.documentVersion
                val bmp = renderEngine.renderPage(
                    uriString = state.uriString,
                    docKey = state.docKey,
                    docVersion = nextVer,
                    pageIndex = validIdx,
                    targetWidthPx = 960
                )
                _uiState.update {
                    it.copy(
                        pages = pages,
                        currentPageIndex = validIdx,
                        documentVersion = nextVer,
                        previewBitmap = bmp,
                        cropRect = NormalizedCropRect(),
                        selectedPreset = CropPreset.FULL_PAGE,
                        hasUnsavedChanges = false,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, statusMessage = "Failed to load page: ${e.message}")
                }
            }
        }
    }

    fun goToPage(index: Int) {
        val state = _uiState.value
        val target = index.coerceIn(0, (state.pages.size - 1).coerceAtLeast(0))
        if (target == state.currentPageIndex) return
        viewModelScope.launch {
            val bmp = renderEngine.renderPage(
                uriString = state.uriString,
                docKey = state.docKey,
                docVersion = state.documentVersion,
                pageIndex = target,
                targetWidthPx = 960
            )
            _uiState.update {
                it.copy(currentPageIndex = target, previewBitmap = bmp)
            }
        }
    }

    fun updateCropRect(rect: NormalizedCropRect) {
        val clamped = NormalizedCropRect(
            left = rect.left.coerceIn(0f, 0.90f),
            top = rect.top.coerceIn(0f, 0.90f),
            right = rect.right.coerceIn((rect.left + 0.08f).coerceAtMost(1f), 1f),
            bottom = rect.bottom.coerceIn((rect.top + 0.08f).coerceAtMost(1f), 1f)
        )
        _uiState.update {
            it.copy(
                cropRect = clamped,
                selectedPreset = if (clamped.isFullPage) CropPreset.FULL_PAGE else null,
                hasUnsavedChanges = !clamped.isFullPage
            )
        }
    }

    fun selectScope(scope: CropScope) {
        _uiState.update { it.copy(scope = scope) }
    }

    fun applyPreset(preset: CropPreset) {
        val state = _uiState.value
        when (preset) {
            CropPreset.AUTO_TRIM -> {
                viewModelScope.launch {
                    val detected = renderEngine.detectAutoTrimBounds(
                        uriString = state.uriString,
                        docKey = state.docKey,
                        docVersion = state.documentVersion,
                        pageIndex = state.currentPageIndex
                    )
                    _uiState.update {
                        it.copy(
                            cropRect = detected,
                            selectedPreset = CropPreset.AUTO_TRIM,
                            hasUnsavedChanges = !detected.isFullPage,
                            statusMessage = if (detected.isFullPage) "Margins already tight" else "Auto-trim margins detected"
                        )
                    }
                }
            }
            CropPreset.FULL_PAGE -> {
                resetCrop()
            }
            CropPreset.TRIM_6_PERCENT -> {
                _uiState.update {
                    it.copy(
                        cropRect = NormalizedCropRect(0.06f, 0.06f, 0.94f, 0.94f),
                        selectedPreset = CropPreset.TRIM_6_PERCENT,
                        hasUnsavedChanges = true
                    )
                }
            }
            CropPreset.RATIO_4_3 -> {
                val rect = centeredAspectCrop(targetRatio = 4f / 3f)
                _uiState.update {
                    it.copy(cropRect = rect, selectedPreset = CropPreset.RATIO_4_3, hasUnsavedChanges = !rect.isFullPage)
                }
            }
            CropPreset.RATIO_16_9 -> {
                val rect = centeredAspectCrop(targetRatio = 16f / 9f)
                _uiState.update {
                    it.copy(cropRect = rect, selectedPreset = CropPreset.RATIO_16_9, hasUnsavedChanges = !rect.isFullPage)
                }
            }
        }
    }

    private fun centeredAspectCrop(targetRatio: Float): NormalizedCropRect {
        val pageAspect = _uiState.value.pages.getOrNull(_uiState.value.currentPageIndex)?.aspectRatio ?: 0.707f
        return if (pageAspect > targetRatio) {
            val wFraction = (targetRatio / pageAspect).coerceIn(0.2f, 1f)
            val pad = (1f - wFraction) / 2f
            NormalizedCropRect(left = pad, top = 0f, right = 1f - pad, bottom = 1f)
        } else {
            val hFraction = (pageAspect / targetRatio).coerceIn(0.2f, 1f)
            val pad = (1f - hFraction) / 2f
            NormalizedCropRect(left = 0f, top = pad, right = 1f, bottom = 1f - pad)
        }
    }

    fun resetCrop() {
        _uiState.update {
            it.copy(
                cropRect = NormalizedCropRect(),
                selectedPreset = CropPreset.FULL_PAGE,
                hasUnsavedChanges = false
            )
        }
    }

    fun saveCrop(onComplete: (() -> Unit)? = null) {
        val state = _uiState.value
        if (!state.hasUnsavedChanges || state.isSaving) {
            onComplete?.invoke()
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val saved = manipulationEngine.applyCrop(
                    sourceUriString = state.uriString,
                    targetUriString = state.uriString,
                    displayName = state.displayName,
                    currentPageIndex = state.currentPageIndex,
                    cropRect = state.cropRect,
                    scope = state.scope
                )
                repository.recordSavedPdf(saved)
                renderEngine.evictDocument(state.docKey)
                val nextVer = state.documentVersion + 1
                val pages = renderEngine.loadDocumentMetadata(saved.uriString)
                val validIdx = state.currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                val bmp = renderEngine.renderPage(
                    uriString = saved.uriString,
                    docKey = state.docKey,
                    docVersion = nextVer,
                    pageIndex = validIdx,
                    targetWidthPx = 960
                )
                _uiState.update {
                    it.copy(
                        uriString = saved.uriString,
                        displayName = saved.displayName,
                        pages = pages,
                        documentVersion = nextVer,
                        previewBitmap = bmp,
                        cropRect = NormalizedCropRect(),
                        selectedPreset = CropPreset.FULL_PAGE,
                        hasUnsavedChanges = false,
                        isSaving = false,
                        statusMessage = "Crop applied to ${saved.displayName}"
                    )
                }
                onComplete?.invoke()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isSaving = false, statusMessage = "Crop failed: ${e.message}")
                }
            }
        }
    }

    fun saveAsCopy() {
        val state = _uiState.value
        if (state.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val saved = if (state.hasUnsavedChanges) {
                    val stem = state.displayName.removeSuffix(".pdf").removeSuffix(".PDF")
                    val copy = manipulationEngine.saveAsCopy(state.uriString, stem)
                    manipulationEngine.applyCrop(
                        sourceUriString = copy.uriString,
                        targetUriString = copy.uriString,
                        displayName = copy.displayName,
                        currentPageIndex = state.currentPageIndex,
                        cropRect = state.cropRect,
                        scope = state.scope
                    )
                } else {
                    manipulationEngine.saveAsCopy(state.uriString, state.displayName)
                }
                repository.recordSavedPdf(saved)
                _uiState.update {
                    it.copy(isSaving = false, statusMessage = "Saved cropped copy: ${saved.displayName}")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false, statusMessage = "Save copy failed: ${e.message}") }
            }
        }
    }

    fun saveToDeviceUri(destinationUri: Uri) {
        val state = _uiState.value
        if (state.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                if (state.hasUnsavedChanges) {
                    manipulationEngine.applyCrop(
                        sourceUriString = state.uriString,
                        targetUriString = destinationUri.toString(),
                        displayName = state.displayName,
                        currentPageIndex = state.currentPageIndex,
                        cropRect = state.cropRect,
                        scope = state.scope
                    )
                } else {
                    manipulationEngine.exportToSafUri(state.uriString, destinationUri)
                }
                _uiState.update { it.copy(isSaving = false, statusMessage = "Exported cropped PDF to device") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false, statusMessage = "Export failed: ${e.message}") }
            }
        }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    companion object {
        fun factory(
            uriString: String,
            displayName: String,
            pageIndex: Int,
            renderEngine: PdfRenderEngine,
            manipulationEngine: PdfManipulationEngine,
            repository: DocumentRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return CropViewModel(
                    initialUriString = uriString,
                    initialDisplayName = displayName,
                    initialPageIndex = pageIndex,
                    renderEngine = renderEngine,
                    manipulationEngine = manipulationEngine,
                    repository = repository
                ) as T
            }
        }
    }
}
