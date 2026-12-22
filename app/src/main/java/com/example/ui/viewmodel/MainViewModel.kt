package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppLanguage
import com.example.data.AppPreferencesRepository
import com.example.data.AppPreferencesState
import com.example.data.LibraryDocument
import com.example.data.LibrarySortOrder
import com.example.data.MarginOption
import com.example.data.PageSizeOption
import com.example.data.PdfEngine
import com.example.data.PdfLibraryRepository
import com.example.data.QualityOption
import com.example.data.ThemeMode
import com.example.ui.i18n.stringsFor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

sealed interface UiEvent {
    data class Snackbar(val message: String) : UiEvent
    data class ErrorDialog(val message: String) : UiEvent
    data class RequestSafSave(val file: File) : UiEvent
    data class OpenEditor(val filePath: String, val isLibraryFile: Boolean) : UiEvent
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val pdfEngine = PdfEngine(application)
    val repository = PdfLibraryRepository(application, pdfEngine)
    val preferencesRepository = AppPreferencesRepository(application)

    val preferences: StateFlow<AppPreferencesState> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppPreferencesState()
        )

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOrder = MutableStateFlow(LibrarySortOrder.DATE_DESC)
    val sortOrder: StateFlow<LibrarySortOrder> = _sortOrder.asStateFlow()

    private val _busyMessage = MutableStateFlow<String?>(null)
    val busyMessage: StateFlow<String?> = _busyMessage.asStateFlow()

    private val _storageUsage = MutableStateFlow(0L to 0L)
    val storageUsage: StateFlow<Pair<Long, Long>> = _storageUsage.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val filteredDocuments: StateFlow<List<LibraryDocument>> = combine(
        repository.documents,
        _searchQuery,
        _sortOrder
    ) { docs, query, sort ->
        val filtered = if (query.isBlank()) docs else {
            val q = query.trim().lowercase()
            docs.filter { it.fileName.lowercase().contains(q) }
        }
        when (sort) {
            LibrarySortOrder.DATE_DESC -> filtered.sortedByDescending { it.lastModifiedMillis }
            LibrarySortOrder.NAME_ASC -> filtered.sortedBy { it.fileName.lowercase() }
            LibrarySortOrder.SIZE_DESC -> filtered.sortedByDescending { it.sizeBytes }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allDocuments: StateFlow<List<LibraryDocument>> = repository.documents

    private var pendingSafFile: File? = null

    init {
        refreshAll()
    }

    private fun currentStrings() = stringsFor(preferences.value.language)

    fun refreshAll() {
        viewModelScope.launch {
            repository.refreshLibrary()
            _storageUsage.value = repository.calculateStorageUsageBytes()
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updateSortOrder(order: LibrarySortOrder) {
        _sortOrder.value = order
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch { preferencesRepository.setLanguage(language) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    }

    fun setDefaultPageSize(option: PageSizeOption) {
        viewModelScope.launch { preferencesRepository.setDefaultPageSize(option) }
    }

    fun setDefaultMargin(option: MarginOption) {
        viewModelScope.launch { preferencesRepository.setDefaultMargin(option) }
    }

    fun setDefaultQuality(option: QualityOption) {
        viewModelScope.launch { preferencesRepository.setDefaultQuality(option) }
    }

    fun clearCache() {
        viewModelScope.launch {
            repository.clearCaches()
            _storageUsage.value = repository.calculateStorageUsageBytes()
            _events.emit(UiEvent.Snackbar(currentStrings().cacheClearedMsg))
        }
    }

    fun renameDocument(doc: LibraryDocument, newName: String) {
        viewModelScope.launch {
            _busyMessage.value = currentStrings().working
            val res = repository.renameDocument(doc, newName)
            _busyMessage.value = null
            if (res.isSuccess) {
                _storageUsage.value = repository.calculateStorageUsageBytes()
                _events.emit(UiEvent.Snackbar(currentStrings().renamedMsg))
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun deleteDocument(doc: LibraryDocument) {
        viewModelScope.launch {
            _busyMessage.value = currentStrings().working
            val res = repository.deleteDocument(doc)
            _busyMessage.value = null
            if (res.isSuccess) {
                _storageUsage.value = repository.calculateStorageUsageBytes()
                _events.emit(UiEvent.Snackbar(currentStrings().deletedMsg))
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun saveToDownloads(doc: LibraryDocument) {
        viewModelScope.launch {
            val file = File(doc.filePath)
            _busyMessage.value = currentStrings().working
            val res = repository.saveToDownloads(file)
            _busyMessage.value = null
            if (res.isSuccess) {
                if (res.getOrDefault(false)) {
                    _events.emit(UiEvent.Snackbar(currentStrings().savedToDownloadsMsg))
                } else {
                    pendingSafFile = file
                    _events.emit(UiEvent.RequestSafSave(file))
                }
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun completeSafSave(targetUri: Uri) {
        val file = pendingSafFile ?: return
        pendingSafFile = null
        viewModelScope.launch {
            _busyMessage.value = currentStrings().working
            val res = repository.copyFileToUri(file, targetUri)
            _busyMessage.value = null
            if (res.isSuccess) {
                _events.emit(UiEvent.Snackbar(currentStrings().savedToDownloadsMsg))
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun handleScannedPages(pageUris: List<Uri>) {
        if (pageUris.isEmpty()) return
        viewModelScope.launch {
            _busyMessage.value = currentStrings().working
            val outputFile = repository.generateUniqueFile(repository.defaultTimestampName("Scan"))
            val items = pageUris.map { com.example.data.ImageDraftItem(uri = it) }
            val res = pdfEngine.createPdfFromImages(
                items = items,
                outputFile = outputFile,
                pageSize = PageSizeOption.A4,
                margin = MarginOption.NORMAL,
                quality = QualityOption.HIGH
            )
            _busyMessage.value = null
            if (res.isSuccess) {
                repository.refreshLibrary()
                _storageUsage.value = repository.calculateStorageUsageBytes()
                _events.emit(UiEvent.Snackbar(currentStrings().scannedSavedMsg))
                _events.emit(UiEvent.OpenEditor(outputFile.absolutePath, isLibraryFile = true))
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun handleScannedPdf(uri: Uri) {
        viewModelScope.launch {
            _busyMessage.value = currentStrings().working
            val res = repository.saveScannedPdf(uri)
            _busyMessage.value = null
            if (res.isSuccess) {
                _storageUsage.value = repository.calculateStorageUsageBytes()
                val doc = res.getOrThrow()
                _events.emit(UiEvent.Snackbar(currentStrings().scannedSavedMsg))
                _events.emit(UiEvent.OpenEditor(doc.filePath, isLibraryFile = true))
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun importExternalPdfForEditing(uri: Uri) {
        viewModelScope.launch {
            _busyMessage.value = currentStrings().working
            val res = repository.copyUriToTempPdf(uri)
            _busyMessage.value = null
            if (res.isSuccess) {
                val (tempFile, _) = res.getOrThrow()
                _events.emit(UiEvent.OpenEditor(tempFile.absolutePath, isLibraryFile = false))
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun importExternalPdfToLibrary(uri: Uri) {
        viewModelScope.launch {
            _busyMessage.value = currentStrings().working
            val res = repository.importPdfToLibrary(uri)
            _busyMessage.value = null
            if (res.isSuccess) {
                _storageUsage.value = repository.calculateStorageUsageBytes()
                val doc = res.getOrThrow()
                _events.emit(UiEvent.OpenEditor(doc.filePath, isLibraryFile = true))
            } else {
                _events.emit(UiEvent.ErrorDialog(currentStrings().errorMessage(res.exceptionOrNull())))
            }
        }
    }

    fun showError(message: String) {
        viewModelScope.launch { _events.emit(UiEvent.ErrorDialog(message)) }
    }

    fun showSnackbar(message: String) {
        viewModelScope.launch { _events.emit(UiEvent.Snackbar(message)) }
    }
}
