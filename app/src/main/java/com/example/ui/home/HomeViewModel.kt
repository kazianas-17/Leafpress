package com.example.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.DocumentRepository
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import com.example.domain.model.RecentFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val filter: RecentFilter = RecentFilter.ALL,
    val documents: List<RecentDocument> = emptyList(),
    val allDocumentCount: Int = 0,
    val isLoading: Boolean = true
)

class HomeViewModel(
    private val repository: DocumentRepository
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(RecentFilter.ALL)
    private val initialized = MutableStateFlow(false)

    val uiState: StateFlow<HomeUiState> = combine(
        repository.recentDocuments,
        selectedFilter,
        initialized
    ) { docs, filter, isReady ->
        val filtered = when (filter) {
            RecentFilter.ALL -> docs
            RecentFilter.PDF -> docs.filter { it.type == DocumentType.PDF }
            RecentFilter.DOCX -> docs.filter { it.type == DocumentType.DOCX }
        }
        HomeUiState(
            filter = filter,
            documents = filtered,
            allDocumentCount = docs.size,
            isLoading = !isReady && docs.isEmpty()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    init {
        viewModelScope.launch {
            repository.initializeDemoDocumentsIfNeeded()
            initialized.value = true
        }
    }

    fun setFilter(filter: RecentFilter) {
        selectedFilter.value = filter
    }

    fun openExternalUri(
        uri: Uri,
        forcedType: DocumentType? = null,
        onReady: (RecentDocument) -> Unit
    ) {
        viewModelScope.launch {
            val doc = repository.registerExternalUri(uri, forcedType)
            onReady(doc)
        }
    }

    fun touchDocument(doc: RecentDocument) {
        viewModelScope.launch {
            repository.touchDocument(doc)
        }
    }

    fun removeRecent(id: String) {
        viewModelScope.launch {
            repository.removeRecent(id)
        }
    }

    companion object {
        fun factory(repository: DocumentRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return HomeViewModel(repository) as T
                }
            }
    }
}
