package com.example.ui.docx

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.docx.DocxEngine
import com.example.data.docx.DocxThemeTokens
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DocxViewerUiState(
    val uriString: String = "",
    val displayName: String = "",
    val rawBodyHtml: String = "",
    val styledHtml: String = "",
    val isLoading: Boolean = true,
    val isExporting: Boolean = false,
    val exportedPdf: RecentDocument? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class DocxViewerViewModel(
    private val initialUriString: String,
    private val initialDisplayName: String,
    private val docxEngine: DocxEngine,
    private val repository: DocumentRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DocxViewerUiState(
            uriString = initialUriString,
            displayName = initialDisplayName
        )
    )
    val uiState: StateFlow<DocxViewerUiState> = _uiState.asStateFlow()

    private var hasLoadedOnce = false

    fun loadWithTheme(tokens: DocxThemeTokens) {
        if (hasLoadedOnce && _uiState.value.rawBodyHtml.isNotEmpty()) {
            val restyled = docxEngine.buildStyledHtml(_uiState.value.rawBodyHtml, tokens)
            _uiState.update { it.copy(styledHtml = restyled) }
            return
        }
        hasLoadedOnce = true
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val converted = docxEngine.convertDocxToHtml(initialUriString, tokens)
                _uiState.update {
                    it.copy(
                        rawBodyHtml = converted.bodyHtml,
                        styledHtml = converted.styledDocumentHtml,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Could not open DOCX: ${e.message ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun exportToPdf(destinationSafUri: Uri? = null) {
        val state = _uiState.value
        if (state.rawBodyHtml.isBlank() || state.isExporting) return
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

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null, exportedPdf = null) }
    }

    companion object {
        fun factory(
            uriString: String,
            displayName: String,
            docxEngine: DocxEngine,
            repository: DocumentRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DocxViewerViewModel(
                    initialUriString = uriString,
                    initialDisplayName = displayName,
                    docxEngine = docxEngine,
                    repository = repository
                ) as T
            }
        }
    }
}
