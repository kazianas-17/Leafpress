package com.example.ui.organizer

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.pdf.PdfManipulationEngine
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.domain.model.OrganizerPageItem
import com.example.domain.model.RecentDocument
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class PageOrganizerUiState(
    val docKey: String = "",
    val uriString: String = "",
    val displayName: String = "",
    val pages: List<OrganizerPageItem> = emptyList(),
    val thumbnailsById: Map<String, Bitmap> = emptyMap(),
    val hasUnsavedChanges: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val statusMessage: String? = null,
    val extractedDocument: RecentDocument? = null
) {
    val selectedCount: Int get() = pages.count { it.isSelected }
}

class PageOrganizerViewModel(
    initialUriString: String,
    initialDisplayName: String,
    private val renderEngine: PdfRenderEngine,
    private val manipulationEngine: PdfManipulationEngine,
    private val repository: DocumentRepository
) : ViewModel() {

    private val docKey = initialUriString.hashCode().toString()
    private var documentVersion = 1

    private val _uiState = MutableStateFlow(
        PageOrganizerUiState(
            docKey = docKey,
            uriString = initialUriString,
            displayName = initialDisplayName
        )
    )
    val uiState: StateFlow<PageOrganizerUiState> = _uiState.asStateFlow()

    init {
        loadPagesAndThumbnails()
    }

    private fun loadPagesAndThumbnails() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val uri = _uiState.value.uriString
                val metadata = renderEngine.loadDocumentMetadata(uri)
                val items = metadata.map { meta ->
                    OrganizerPageItem(
                        id = UUID.randomUUID().toString(),
                        originalPageIndex = meta.pageIndex,
                        rotationDegrees = 0,
                        isSelected = false
                    )
                }
                _uiState.update { it.copy(pages = items, isLoading = false, hasUnsavedChanges = false) }

                // Populate memory thumbnail cache keyed strictly by stable page.id
                val thumbMap = mutableMapOf<String, Bitmap>()
                for (item in items) {
                    val bmp = renderEngine.renderPage(
                        uriString = uri,
                        docKey = docKey,
                        docVersion = documentVersion,
                        pageIndex = item.originalPageIndex,
                        targetWidthPx = 360
                    )
                    if (bmp != null) {
                        thumbMap[item.id] = bmp
                        _uiState.update { state ->
                            state.copy(thumbnailsById = state.thumbnailsById + (item.id to bmp))
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, statusMessage = "Unable to load pages: ${e.message}")
                }
            }
        }
    }

    fun toggleSelect(pageId: String) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { item ->
                    if (item.id == pageId) item.copy(isSelected = !item.isSelected) else item
                }
            )
        }
    }

    fun clearSelection() {
        _uiState.update { state ->
            state.copy(pages = state.pages.map { it.copy(isSelected = false) })
        }
    }

    fun movePage(fromIndex: Int, toIndex: Int) {
        val current = _uiState.value.pages
        if (fromIndex == toIndex || fromIndex !in current.indices || toIndex !in current.indices) return
        val mutable = current.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        _uiState.update {
            it.copy(pages = mutable, hasUnsavedChanges = true)
        }
    }

    fun rotateSelected(deltaDegrees: Int) {
        _uiState.update { state ->
            val targets = if (state.selectedCount > 0) {
                state.pages.filter { it.isSelected }.map { it.id }.toSet()
            } else {
                state.pages.map { it.id }.toSet()
            }
            state.copy(
                pages = state.pages.map { item ->
                    if (item.id in targets) {
                        item.copy(rotationDegrees = ((item.rotationDegrees + deltaDegrees) % 360 + 360) % 360)
                    } else item
                },
                hasUnsavedChanges = true
            )
        }
    }

    fun rotateSinglePage(pageId: String, deltaDegrees: Int) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { item ->
                    if (item.id == pageId) {
                        item.copy(rotationDegrees = ((item.rotationDegrees + deltaDegrees) % 360 + 360) % 360)
                    } else item
                },
                hasUnsavedChanges = true
            )
        }
    }

    fun duplicateSelected() {
        _uiState.update { state ->
            val selected = state.pages.filter { it.isSelected }
            if (selected.isEmpty()) return@update state

            val updatedList = mutableListOf<OrganizerPageItem>()
            val updatedThumbs = state.thumbnailsById.toMutableMap()

            for (item in state.pages) {
                updatedList.add(item)
                if (item.isSelected) {
                    val cloneId = UUID.randomUUID().toString()
                    val clone = item.copy(id = cloneId, isSelected = false)
                    updatedList.add(clone)
                    // Share existing cached bitmap by clone's stable id — zero re-render flicker
                    state.thumbnailsById[item.id]?.let { bmp ->
                        updatedThumbs[cloneId] = bmp
                    }
                }
            }
            state.copy(
                pages = updatedList,
                thumbnailsById = updatedThumbs,
                hasUnsavedChanges = true,
                statusMessage = "Duplicated ${selected.size} ${if (selected.size == 1) "page" else "pages"}"
            )
        }
    }

    fun deleteSelected() {
        _uiState.update { state ->
            val remaining = state.pages.filterNot { it.isSelected }
            if (remaining.isEmpty()) {
                return@update state.copy(statusMessage = "A PDF must keep at least 1 page.")
            }
            val deletedCount = state.pages.size - remaining.size
            if (deletedCount == 0) return@update state
            state.copy(
                pages = remaining,
                hasUnsavedChanges = true,
                statusMessage = "Removed $deletedCount ${if (deletedCount == 1) "page" else "pages"}"
            )
        }
    }

    fun extractSelected() {
        val state = _uiState.value
        val selected = state.pages.filter { it.isSelected }
        if (selected.isEmpty() || state.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val extracted = manipulationEngine.extractPages(
                    sourceUriString = state.uriString,
                    baseDisplayName = state.displayName,
                    selectedPages = selected
                )
                val doc = repository.recordSavedPdf(extracted)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        extractedDocument = doc,
                        statusMessage = "Extracted ${selected.size} pages to ${extracted.displayName}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false, statusMessage = "Extract failed: ${e.message}") }
            }
        }
    }

    fun saveChanges(onComplete: (() -> Unit)? = null) {
        val state = _uiState.value
        if (!state.hasUnsavedChanges || state.isSaving) {
            onComplete?.invoke()
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val saved = manipulationEngine.applyPageOrganization(
                    sourceUriString = state.uriString,
                    targetUriString = state.uriString,
                    displayName = state.displayName,
                    pages = state.pages
                )
                repository.recordSavedPdf(saved)
                renderEngine.evictDocument(state.docKey)
                documentVersion++

                // Re-index pages to match newly saved file while keeping existing cached thumbnails cleanly
                val reindexed = state.pages.mapIndexed { newIdx, item ->
                    item.copy(originalPageIndex = newIdx, rotationDegrees = 0, isSelected = false)
                }
                _uiState.update {
                    it.copy(
                        uriString = saved.uriString,
                        displayName = saved.displayName,
                        pages = reindexed,
                        hasUnsavedChanges = false,
                        isSaving = false,
                        statusMessage = "Saved page order to ${saved.displayName}"
                    )
                }
                onComplete?.invoke()
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false, statusMessage = "Save failed: ${e.message}") }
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
                    manipulationEngine.applyPageOrganization(
                        sourceUriString = state.uriString,
                        targetUriString = copy.uriString,
                        displayName = copy.displayName,
                        pages = state.pages
                    )
                } else {
                    manipulationEngine.saveAsCopy(state.uriString, state.displayName)
                }
                repository.recordSavedPdf(saved)
                _uiState.update {
                    it.copy(isSaving = false, statusMessage = "Saved copy: ${saved.displayName}")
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
                manipulationEngine.applyPageOrganization(
                    sourceUriString = state.uriString,
                    targetUriString = destinationUri.toString(),
                    displayName = state.displayName,
                    pages = state.pages
                )
                _uiState.update { it.copy(isSaving = false, statusMessage = "Exported organized PDF to device") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false, statusMessage = "Export failed: ${e.message}") }
            }
        }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun clearExtractedDocument() {
        _uiState.update { it.copy(extractedDocument = null) }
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
                return PageOrganizerViewModel(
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
