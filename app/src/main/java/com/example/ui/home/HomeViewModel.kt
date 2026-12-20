package com.example.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.DocumentRepository
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import com.example.domain.model.RecentFilter
import com.example.domain.model.isPresentationFamily
import com.example.domain.model.isSpreadsheetFamily
import com.example.domain.model.isWordFamily
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val filter: RecentFilter = RecentFilter.ALL,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val continueReading: RecentDocument? = null,
    val documents: List<RecentDocument> = emptyList(),
    val allDocuments: List<RecentDocument> = emptyList(),
    val isLoading: Boolean = true
)

class HomeViewModel(
    private val repository: DocumentRepository
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(RecentFilter.ALL)
    private val searchQuery = MutableStateFlow("")
    private val isSearchActive = MutableStateFlow(false)
    private val initialized = MutableStateFlow(false)

    val uiState: StateFlow<HomeUiState> = combine(
        repository.recentDocuments,
        selectedFilter,
        searchQuery,
        isSearchActive,
        initialized
    ) { docs, filter, query, searchOpen, isReady ->
        val byType = when (filter) {
            RecentFilter.ALL -> docs
            RecentFilter.PDF -> docs.filter { it.type == DocumentType.PDF }
            RecentFilter.EPUB -> docs.filter { it.type == DocumentType.EPUB }
            RecentFilter.DOCX -> docs.filter { it.type.isWordFamily }
            RecentFilter.SPREADSHEET -> docs.filter { it.type.isSpreadsheetFamily }
            RecentFilter.PRESENTATION -> docs.filter { it.type.isPresentationFamily }
            RecentFilter.MARKDOWN -> docs.filter { it.type == DocumentType.MARKDOWN }
            RecentFilter.HTML -> docs.filter { it.type == DocumentType.HTML }
            RecentFilter.TEXT -> docs.filter { it.type == DocumentType.TEXT }
        }
        val trimmed = query.trim()
        val filtered = if (trimmed.isEmpty()) {
            byType
        } else {
            byType.filter { it.displayName.contains(trimmed, ignoreCase = true) }
        }
        HomeUiState(
            filter = filter,
            searchQuery = query,
            isSearchActive = searchOpen,
            continueReading = docs.firstOrNull(),
            documents = filtered,
            allDocuments = docs,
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

    fun toggleSearch(active: Boolean) {
        isSearchActive.value = active
        if (!active) searchQuery.value = ""
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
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

    fun toggleFavorite(doc: RecentDocument) {
        viewModelScope.launch {
            repository.toggleFavorite(doc.id, !doc.isFavorite)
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
