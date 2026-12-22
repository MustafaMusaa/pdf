package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.LibraryDocument
import com.example.data.MergeDraftItem
import com.example.data.PdfEngine
import com.example.data.PdfError
import com.example.data.PdfLibraryRepository
import com.example.ui.components.moved
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class MergeUiState(
    val items: List<MergeDraftItem> = emptyList(),
    val isLoading: Boolean = false,
    val isMerging: Boolean = false,
    val progress: Float = 0f,
    val error: Throwable? = null,
    val mergedFile: File? = null
)

class MergeViewModel(
    private val pdfEngine: PdfEngine,
    private val repository: PdfLibraryRepository
) : ViewModel() {

    private val _state = MutableStateFlow(MergeUiState())
    val state: StateFlow<MergeUiState> = _state.asStateFlow()

    fun addPdfUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val added = mutableListOf<MergeDraftItem>()
            var firstError: Throwable? = null

            for (uri in uris) {
                val res = repository.copyUriToTempPdf(uri)
                if (res.isSuccess) {
                    val (file, name) = res.getOrThrow()
                    val count = pdfEngine.inspectPdf(file).getOrDefault(0)
                    added.add(
                        MergeDraftItem(
                            displayName = name,
                            tempFilePath = file.absolutePath,
                            pageCount = count,
                            sizeBytes = file.length()
                        )
                    )
                } else if (firstError == null) {
                    firstError = res.exceptionOrNull()
                }
            }
            _state.update { current ->
                current.copy(
                    items = current.items + added,
                    isLoading = false,
                    error = firstError
                )
            }
        }
    }

    fun addLibraryDocuments(docs: List<LibraryDocument>) {
        if (docs.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val added = mutableListOf<MergeDraftItem>()
            var firstError: Throwable? = null
            for (doc in docs) {
                val file = File(doc.filePath)
                val check = pdfEngine.inspectPdf(file)
                if (check.isSuccess) {
                    added.add(
                        MergeDraftItem(
                            displayName = doc.fileName,
                            tempFilePath = doc.filePath,
                            pageCount = check.getOrDefault(doc.pageCount),
                            sizeBytes = doc.sizeBytes
                        )
                    )
                } else if (firstError == null) {
                    firstError = check.exceptionOrNull()
                }
            }
            _state.update { current ->
                current.copy(
                    items = current.items + added,
                    isLoading = false,
                    error = firstError
                )
            }
        }
    }

    fun removeItem(id: String) {
        _state.update { current ->
            current.copy(items = current.items.filterNot { it.id == id })
        }
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        _state.update { current ->
            current.copy(items = current.items.moved(fromIndex, toIndex))
        }
    }

    fun suggestFileName(): String = repository.defaultTimestampName("Merged")

    fun mergeNow(requestedName: String) {
        val current = _state.value
        if (current.items.size < 2) {
            _state.update { it.copy(error = PdfError.MinimumMergeCount) }
            return
        }
        val outputFile = repository.generateUniqueFile(requestedName)
        viewModelScope.launch {
            _state.update { it.copy(isMerging = true, progress = 0f, error = null) }
            val res = pdfEngine.mergePdfs(
                sourceFiles = current.items.map { File(it.tempFilePath) },
                outputFile = outputFile,
                onProgress = { p -> _state.update { it.copy(progress = p) } }
            )
            if (res.isSuccess) {
                repository.refreshLibrary()
                _state.update { it.copy(isMerging = false, progress = 1f, mergedFile = outputFile) }
            } else {
                _state.update { it.copy(isMerging = false, error = res.exceptionOrNull()) }
            }
        }
    }

    fun consumeError() {
        _state.update { it.copy(error = null) }
    }

    fun consumeMerged() {
        _state.update { it.copy(mergedFile = null) }
    }
}
