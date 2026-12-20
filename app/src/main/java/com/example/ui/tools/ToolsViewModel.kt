package com.example.ui.tools

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.pdf.PdfManipulationEngine
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.domain.model.CombinePageSize
import com.example.domain.model.CombineSourceItem
import com.example.domain.model.MergeSourceItem
import com.example.domain.model.RecentDocument
import com.example.domain.model.SplitMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ToolsUiState(
    // Merge state
    val mergeQueue: List<MergeSourceItem> = emptyList(),
    val mergeOutputName: String = "Merged_Document.pdf",
    val mergeResult: RecentDocument? = null,

    // Split state
    val splitSource: RecentDocument? = null,
    val splitMode: SplitMode = SplitMode.CUSTOM_RANGES,
    val splitCustomRanges: String = "1-2, 3-4",
    val splitEveryN: Int = 2,
    val splitResults: List<RecentDocument> = emptyList(),

    // Combine state
    val combineQueue: List<CombineSourceItem> = emptyList(),
    val combinePageSize: CombinePageSize = CombinePageSize.A4,
    val combineOutputName: String = "Combined_Leafpress.pdf",
    val combineResult: RecentDocument? = null,

    // Compress state
    val compressSource: RecentDocument? = null,
    val compressResult: RecentDocument? = null,
    val compressOriginalBytes: Long = 0L,
    val compressOutputBytes: Long = 0L,
    val compressSavedPercent: Int = 0,

    val isProcessing: Boolean = false,
    val statusMessage: String? = null
)

class ToolsViewModel(
    private val renderEngine: PdfRenderEngine,
    private val manipulationEngine: PdfManipulationEngine,
    private val repository: DocumentRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ToolsUiState())
    val uiState: StateFlow<ToolsUiState> = _uiState.asStateFlow()

    // --- MERGE ---
    fun addMergeUris(uris: List<Uri>) {
        viewModelScope.launch {
            val newItems = uris.map { uri ->
                val (name, size) = repository.queryDisplayNameAndSize(uri)
                val pages = renderEngine.getPageCount(uri.toString())
                MergeSourceItem(
                    id = UUID.randomUUID().toString(),
                    uriString = uri.toString(),
                    displayName = name,
                    pageCount = pages,
                    sizeBytes = size
                )
            }
            _uiState.update { it.copy(mergeQueue = it.mergeQueue + newItems, mergeResult = null) }
        }
    }

    fun addRecentToMerge(doc: RecentDocument) {
        val item = MergeSourceItem(
            id = UUID.randomUUID().toString(),
            uriString = doc.uriString,
            displayName = doc.displayName,
            pageCount = doc.pageCount,
            sizeBytes = doc.sizeBytes
        )
        _uiState.update { it.copy(mergeQueue = it.mergeQueue + item, mergeResult = null) }
    }

    fun moveMergeItem(index: Int, delta: Int) {
        val list = _uiState.value.mergeQueue.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return
        val item = list.removeAt(index)
        list.add(target, item)
        _uiState.update { it.copy(mergeQueue = list) }
    }

    fun removeMergeItem(id: String) {
        _uiState.update { it.copy(mergeQueue = it.mergeQueue.filterNot { item -> item.id == id }) }
    }

    fun setMergeOutputName(name: String) {
        _uiState.update { it.copy(mergeOutputName = name) }
    }

    fun executeMerge(destinationSafUri: Uri? = null) {
        val state = _uiState.value
        if (state.mergeQueue.size < 2 || state.isProcessing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, statusMessage = null) }
            try {
                val saved = manipulationEngine.mergePdfs(
                    sourceUriStrings = state.mergeQueue.map { it.uriString },
                    outputName = state.mergeOutputName,
                    destinationSafUri = destinationSafUri
                )
                val doc = repository.recordSavedPdf(saved)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        mergeResult = doc,
                        statusMessage = "Merged ${state.mergeQueue.size} PDFs into ${saved.displayName}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isProcessing = false, statusMessage = "Merge failed: ${e.message}") }
            }
        }
    }

    // --- SPLIT ---
    fun selectSplitDocument(doc: RecentDocument) {
        val defaultRange = if (doc.pageCount >= 2) "1-${doc.pageCount / 2}, ${(doc.pageCount / 2) + 1}-${doc.pageCount}" else "1"
        _uiState.update {
            it.copy(
                splitSource = doc,
                splitCustomRanges = defaultRange,
                splitResults = emptyList()
            )
        }
    }

    fun selectSplitUri(uri: Uri) {
        viewModelScope.launch {
            val doc = repository.registerExternalUri(uri)
            selectSplitDocument(doc)
        }
    }

    fun setSplitMode(mode: SplitMode) {
        _uiState.update { it.copy(splitMode = mode) }
    }

    fun setSplitCustomRanges(ranges: String) {
        _uiState.update { it.copy(splitCustomRanges = ranges) }
    }

    fun setSplitEveryN(n: Int) {
        _uiState.update { it.copy(splitEveryN = n.coerceIn(1, 50)) }
    }

    fun executeSplit() {
        val state = _uiState.value
        val source = state.splitSource ?: return
        if (state.isProcessing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, statusMessage = null) }
            try {
                val outputs = manipulationEngine.splitPdf(
                    sourceUriString = source.uriString,
                    baseDisplayName = source.displayName,
                    mode = state.splitMode,
                    customRanges = state.splitCustomRanges,
                    everyNPages = state.splitEveryN
                )
                val docs = outputs.map { repository.recordSavedPdf(it) }
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        splitResults = docs,
                        statusMessage = "Split into ${docs.size} PDF ${if (docs.size == 1) "file" else "files"}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isProcessing = false, statusMessage = "Split failed: ${e.message}") }
            }
        }
    }

    // --- COMBINE ---
    fun addCombineImages(uris: List<Uri>) {
        viewModelScope.launch {
            val newItems = uris.mapIndexed { idx, uri ->
                val (name, _) = repository.queryDisplayNameAndSize(uri)
                CombineSourceItem(
                    id = UUID.randomUUID().toString(),
                    uriString = uri.toString(),
                    displayName = name.ifBlank { "Image_${idx + 1}.jpg" },
                    isPdf = false,
                    pageCount = 1
                )
            }
            _uiState.update { it.copy(combineQueue = it.combineQueue + newItems, combineResult = null) }
        }
    }

    fun addCombinePdfs(uris: List<Uri>) {
        viewModelScope.launch {
            val newItems = uris.map { uri ->
                val (name, _) = repository.queryDisplayNameAndSize(uri)
                val pages = renderEngine.getPageCount(uri.toString()).coerceAtLeast(1)
                CombineSourceItem(
                    id = UUID.randomUUID().toString(),
                    uriString = uri.toString(),
                    displayName = name,
                    isPdf = true,
                    pageCount = pages
                )
            }
            _uiState.update { it.copy(combineQueue = it.combineQueue + newItems, combineResult = null) }
        }
    }

    fun addRecentPdfToCombine(doc: RecentDocument) {
        val item = CombineSourceItem(
            id = UUID.randomUUID().toString(),
            uriString = doc.uriString,
            displayName = doc.displayName,
            isPdf = true,
            pageCount = doc.pageCount.coerceAtLeast(1)
        )
        _uiState.update { it.copy(combineQueue = it.combineQueue + item, combineResult = null) }
    }

    fun moveCombineItem(index: Int, delta: Int) {
        val list = _uiState.value.combineQueue.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return
        val item = list.removeAt(index)
        list.add(target, item)
        _uiState.update { it.copy(combineQueue = list) }
    }

    fun removeCombineItem(id: String) {
        _uiState.update { it.copy(combineQueue = it.combineQueue.filterNot { item -> item.id == id }) }
    }

    fun setCombinePageSize(size: CombinePageSize) {
        _uiState.update { it.copy(combinePageSize = size) }
    }

    fun setCombineOutputName(name: String) {
        _uiState.update { it.copy(combineOutputName = name) }
    }

    fun executeCombine(destinationSafUri: Uri? = null) {
        val state = _uiState.value
        if (state.combineQueue.isEmpty() || state.isProcessing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, statusMessage = null) }
            try {
                val saved = manipulationEngine.combineToPdf(
                    items = state.combineQueue,
                    pageSize = state.combinePageSize,
                    outputName = state.combineOutputName,
                    destinationSafUri = destinationSafUri
                )
                val doc = repository.recordSavedPdf(saved)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        combineResult = doc,
                        statusMessage = "Combined into ${saved.displayName} (${saved.pageCount} pages)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isProcessing = false, statusMessage = "Combine failed: ${e.message}") }
            }
        }
    }

    // --- COMPRESS ---
    fun selectCompressDocument(doc: RecentDocument) {
        _uiState.update {
            it.copy(
                compressSource = doc,
                compressResult = null,
                compressOriginalBytes = doc.sizeBytes,
                compressOutputBytes = 0L,
                compressSavedPercent = 0
            )
        }
    }

    fun selectCompressUri(uri: Uri) {
        viewModelScope.launch {
            val doc = repository.registerExternalUri(uri)
            selectCompressDocument(doc)
        }
    }

    fun executeCompress() {
        val state = _uiState.value
        val source = state.compressSource ?: return
        if (state.isProcessing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, statusMessage = null) }
            try {
                val res = manipulationEngine.compressPdf(
                    sourceUriString = source.uriString,
                    baseDisplayName = source.displayName
                )
                val doc = repository.recordSavedPdf(res.saved)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        compressResult = doc,
                        compressOriginalBytes = res.originalSizeBytes,
                        compressOutputBytes = res.compressedSizeBytes,
                        compressSavedPercent = res.savedPercent,
                        statusMessage = "Compressed ${res.saved.displayName} (${res.savedPercent}% smaller)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isProcessing = false, statusMessage = "Compression failed: ${e.message}")
                }
            }
        }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    companion object {
        fun factory(
            renderEngine: PdfRenderEngine,
            manipulationEngine: PdfManipulationEngine,
            repository: DocumentRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ToolsViewModel(renderEngine, manipulationEngine, repository) as T
            }
        }
    }
}
