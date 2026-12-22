package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ImageDraftItem
import com.example.data.MarginOption
import com.example.data.PageSizeOption
import com.example.data.PdfEngine
import com.example.data.PdfLibraryRepository
import com.example.data.QualityOption
import com.example.ui.components.moved
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class ImagesToPdfUiState(
    val items: List<ImageDraftItem> = emptyList(),
    val pageSize: PageSizeOption = PageSizeOption.A4,
    val margin: MarginOption = MarginOption.NORMAL,
    val quality: QualityOption = QualityOption.BALANCED,
    val isExporting: Boolean = false,
    val progress: Float = 0f,
    val error: Throwable? = null,
    val exportedFile: File? = null
)

class ImagesToPdfViewModel(
    private val pdfEngine: PdfEngine,
    private val repository: PdfLibraryRepository,
    initialPageSize: PageSizeOption,
    initialMargin: MarginOption,
    initialQuality: QualityOption
) : ViewModel() {

    private val _state = MutableStateFlow(
        ImagesToPdfUiState(
            pageSize = initialPageSize,
            margin = initialMargin,
            quality = initialQuality
        )
    )
    val state: StateFlow<ImagesToPdfUiState> = _state.asStateFlow()

    fun addImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val resolvedItems = uris.map { uri ->
                val cached = repository.copyImageUriToCache(uri).getOrNull()
                val stableUri = if (cached != null) Uri.fromFile(cached) else uri
                ImageDraftItem(uri = stableUri)
            }
            _state.update { current ->
                current.copy(items = current.items + resolvedItems)
            }
        }
    }

    fun removeItem(id: String) {
        _state.update { current ->
            current.copy(items = current.items.filterNot { it.id == id })
        }
    }

    fun rotateItem(id: String) {
        _state.update { current ->
            current.copy(
                items = current.items.map { item ->
                    if (item.id == id) item.copy(rotationDegrees = (item.rotationDegrees + 90) % 360)
                    else item
                }
            )
        }
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        _state.update { current ->
            current.copy(items = current.items.moved(fromIndex, toIndex))
        }
    }

    fun clearAll() {
        _state.update { it.copy(items = emptyList()) }
    }

    fun setPageSize(option: PageSizeOption) {
        _state.update { it.copy(pageSize = option) }
    }

    fun setMargin(option: MarginOption) {
        _state.update { it.copy(margin = option) }
    }

    fun setQuality(option: QualityOption) {
        _state.update { it.copy(quality = option) }
    }

    fun suggestFileName(): String = repository.defaultTimestampName("Images")

    fun exportPdf(requestedName: String) {
        val current = _state.value
        if (current.items.isEmpty() || current.isExporting) return

        val outputFile = repository.generateUniqueFile(requestedName)
        viewModelScope.launch {
            _state.update { it.copy(isExporting = true, progress = 0f, error = null) }
            val result = pdfEngine.createPdfFromImages(
                items = current.items,
                outputFile = outputFile,
                pageSize = current.pageSize,
                margin = current.margin,
                quality = current.quality,
                onProgress = { p -> _state.update { it.copy(progress = p) } }
            )
            if (result.isSuccess) {
                repository.refreshLibrary()
                _state.update { it.copy(isExporting = false, progress = 1f, exportedFile = outputFile) }
            } else {
                _state.update { it.copy(isExporting = false, error = result.exceptionOrNull()) }
            }
        }
    }

    fun consumeError() {
        _state.update { it.copy(error = null) }
    }

    fun consumeExported() {
        _state.update { it.copy(exportedFile = null) }
    }
}
