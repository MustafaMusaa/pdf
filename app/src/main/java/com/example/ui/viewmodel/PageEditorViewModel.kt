package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EditorPageItem
import com.example.data.PageSource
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
import java.util.UUID

data class PageEditorUiState(
    val sourceFilePath: String,
    val sourceDisplayName: String,
    val isLibraryFile: Boolean,
    val pages: List<EditorPageItem> = emptyList(),
    val undoStackSize: Int = 0,
    val hasUnsavedChanges: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val progress: Float = 0f,
    val error: Throwable? = null,
    val lastSavedFile: File? = null,
    val lastExtractedFile: File? = null,
    val lastPageDeleteWarning: Boolean = false
)

class PageEditorViewModel(
    private val sourceFilePath: String,
    val isLibraryFile: Boolean,
    private val pdfEngine: PdfEngine,
    private val repository: PdfLibraryRepository
) : ViewModel() {

    private val undoStack = ArrayDeque<List<EditorPageItem>>()

    private val _state = MutableStateFlow(
        PageEditorUiState(
            sourceFilePath = sourceFilePath,
            sourceDisplayName = File(sourceFilePath).name,
            isLibraryFile = isLibraryFile
        )
    )
    val state: StateFlow<PageEditorUiState> = _state.asStateFlow()

    // In-memory LRU thumbnail cache for editor pages
    private val thumbCache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    init {
        loadDocument()
    }

    private fun loadDocument() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val file = File(sourceFilePath)
            val res = pdfEngine.readEditorPages(file)
            if (res.isSuccess) {
                undoStack.clear()
                _state.update {
                    it.copy(
                        pages = res.getOrThrow(),
                        undoStackSize = 0,
                        hasUnsavedChanges = false,
                        isLoading = false
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        isLoading = false,
                        error = res.exceptionOrNull()
                    )
                }
            }
        }
    }

    private fun pushUndoSnapshot() {
        val snapshot = _state.value.pages.map { it.copy(isSelected = false) }
        undoStack.addLast(snapshot)
        if (undoStack.size > 30) {
            undoStack.removeFirst()
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val previous = undoStack.removeLast()
        _state.update {
            it.copy(
                pages = previous,
                undoStackSize = undoStack.size,
                hasUnsavedChanges = undoStack.isNotEmpty()
            )
        }
    }

    fun toggleSelection(id: String) {
        _state.update { current ->
            current.copy(
                pages = current.pages.map { item ->
                    if (item.id == id) item.copy(isSelected = !item.isSelected) else item
                }
            )
        }
    }

    fun selectAll() {
        _state.update { current ->
            current.copy(pages = current.pages.map { it.copy(isSelected = true) })
        }
    }

    fun clearSelection() {
        _state.update { current ->
            current.copy(pages = current.pages.map { it.copy(isSelected = false) })
        }
    }

    fun movePage(fromIndex: Int, toIndex: Int, pushUndo: Boolean = true) {
        if (fromIndex == toIndex) return
        if (pushUndo) pushUndoSnapshot()
        _state.update { current ->
            current.copy(
                pages = current.pages.moved(fromIndex, toIndex),
                undoStackSize = undoStack.size,
                hasUnsavedChanges = true
            )
        }
    }

    fun rotatePage(id: String) {
        pushUndoSnapshot()
        _state.update { current ->
            current.copy(
                pages = current.pages.map { item ->
                    if (item.id == id) item.copy(rotationDelta = (item.rotationDelta + 90) % 360)
                    else item
                },
                undoStackSize = undoStack.size,
                hasUnsavedChanges = true
            )
        }
    }

    fun rotateSelected() {
        val currentPages = _state.value.pages
        if (currentPages.none { it.isSelected }) return
        pushUndoSnapshot()
        _state.update { current ->
            current.copy(
                pages = current.pages.map { item ->
                    if (item.isSelected) item.copy(rotationDelta = (item.rotationDelta + 90) % 360)
                    else item
                },
                undoStackSize = undoStack.size,
                hasUnsavedChanges = true
            )
        }
    }

    fun duplicatePage(id: String) {
        val currentPages = _state.value.pages
        val index = currentPages.indexOfFirst { it.id == id }
        if (index < 0) return
        pushUndoSnapshot()
        val copy = currentPages[index].copy(id = UUID.randomUUID().toString(), isSelected = false)
        val updated = currentPages.toMutableList().apply { add(index + 1, copy) }
        _state.update {
            it.copy(pages = updated, undoStackSize = undoStack.size, hasUnsavedChanges = true)
        }
    }

    fun deletePage(id: String) {
        val currentPages = _state.value.pages
        if (currentPages.size <= 1) {
            _state.update { it.copy(lastPageDeleteWarning = true) }
            return
        }
        pushUndoSnapshot()
        _state.update {
            it.copy(
                pages = currentPages.filterNot { p -> p.id == id },
                undoStackSize = undoStack.size,
                hasUnsavedChanges = true
            )
        }
    }

    fun deleteSelected() {
        val currentPages = _state.value.pages
        val remaining = currentPages.filterNot { it.isSelected }
        if (remaining.size == currentPages.size) return
        if (remaining.isEmpty()) {
            _state.update { it.copy(lastPageDeleteWarning = true) }
            return
        }
        pushUndoSnapshot()
        _state.update {
            it.copy(pages = remaining, undoStackSize = undoStack.size, hasUnsavedChanges = true)
        }
    }

    fun addImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, progress = 0f, error = null) }
            val newItems = mutableListOf<EditorPageItem>()
            uris.forEachIndexed { idx, uri ->
                val copied = repository.copyImageUriToCache(uri)
                if (copied.isSuccess) {
                    newItems.add(
                        EditorPageItem(source = PageSource.ImagePage(copied.getOrThrow().absolutePath))
                    )
                }
                _state.update { it.copy(progress = (idx + 1f) / uris.size) }
            }
            if (newItems.isNotEmpty()) {
                pushUndoSnapshot()
                _state.update { current ->
                    current.copy(
                        pages = current.pages + newItems,
                        undoStackSize = undoStack.size,
                        hasUnsavedChanges = true,
                        isSaving = false
                    )
                }
            } else {
                _state.update { it.copy(isSaving = false, error = PdfError.CorruptedFile) }
            }
        }
    }

    fun addCameraFile(file: File) {
        if (!file.exists() || file.length() == 0L) return
        pushUndoSnapshot()
        _state.update { current ->
            current.copy(
                pages = current.pages + EditorPageItem(source = PageSource.ImagePage(file.absolutePath)),
                undoStackSize = undoStack.size,
                hasUnsavedChanges = true
            )
        }
    }

    fun addPagesFromPdf(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, progress = 0f, error = null) }
            val copied = repository.copyUriToTempPdf(uri)
            if (copied.isFailure) {
                _state.update { it.copy(isSaving = false, error = copied.exceptionOrNull()) }
                return@launch
            }
            val (tempFile, _) = copied.getOrThrow()
            val extraPages = pdfEngine.readEditorPages(tempFile)
            if (extraPages.isFailure) {
                tempFile.delete()
                _state.update { it.copy(isSaving = false, error = extraPages.exceptionOrNull()) }
                return@launch
            }
            pushUndoSnapshot()
            _state.update { current ->
                current.copy(
                    pages = current.pages + extraPages.getOrThrow(),
                    undoStackSize = undoStack.size,
                    hasUnsavedChanges = true,
                    isSaving = false
                )
            }
        }
    }

    fun suggestCopyName(): String {
        val base = File(sourceFilePath).nameWithoutExtension
        return "${base}_edited"
    }

    fun suggestExtractName(): String {
        val base = File(sourceFilePath).nameWithoutExtension
        return "${base}_extracted"
    }

    fun saveAsNewCopy(requestedName: String) {
        val pages = _state.value.pages
        if (pages.isEmpty()) return
        val outputFile = repository.generateUniqueFile(requestedName)
        performSave(pages, outputFile, isExtract = false, clearUnsaved = true)
    }

    fun overwriteOriginal() {
        val pages = _state.value.pages
        if (pages.isEmpty() || !isLibraryFile) return
        val outputFile = File(sourceFilePath)
        performSave(pages, outputFile, isExtract = false, clearUnsaved = true)
    }

    fun extractSelected(requestedName: String) {
        val selected = _state.value.pages.filter { it.isSelected }
        if (selected.isEmpty()) {
            _state.update { it.copy(error = PdfError.EmptyDocument) }
            return
        }
        val outputFile = repository.generateUniqueFile(requestedName)
        performSave(selected, outputFile, isExtract = true, clearUnsaved = false)
    }

    private fun performSave(
        pagesToWrite: List<EditorPageItem>,
        outputFile: File,
        isExtract: Boolean,
        clearUnsaved: Boolean
    ) {
        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, progress = 0f, error = null) }
            val res = pdfEngine.assembleEditedPdf(
                pages = pagesToWrite,
                outputFile = outputFile,
                onProgress = { p -> _state.update { it.copy(progress = p) } }
            )
            if (res.isSuccess) {
                repository.invalidateThumbnail(outputFile.absolutePath)
                repository.refreshLibrary()
                if (clearUnsaved) {
                    undoStack.clear()
                    thumbCache.evictAll()
                }
                _state.update { current ->
                    current.copy(
                        isSaving = false,
                        progress = 1f,
                        hasUnsavedChanges = if (clearUnsaved) false else current.hasUnsavedChanges,
                        undoStackSize = if (clearUnsaved) 0 else current.undoStackSize,
                        lastSavedFile = if (isExtract) null else outputFile,
                        lastExtractedFile = if (isExtract) outputFile else null
                    )
                }
            } else {
                _state.update { it.copy(isSaving = false, error = res.exceptionOrNull()) }
            }
        }
    }

    suspend fun loadThumbnail(item: EditorPageItem): Bitmap? {
        val key = when (val s = item.source) {
            is PageSource.PdfPage -> "pdf_${s.filePath}_${s.pageIndex}_${item.rotationDelta}"
            is PageSource.ImagePage -> "img_${s.imagePath}_${item.rotationDelta}"
        }
        thumbCache.get(key)?.let { return it }

        val bmp = when (val s = item.source) {
            is PageSource.PdfPage -> pdfEngine.renderPdfPageBitmap(
                file = File(s.filePath),
                pageIndex = s.pageIndex,
                targetWidthPx = 320,
                rotationDelta = item.rotationDelta
            )
            is PageSource.ImagePage -> pdfEngine.renderImageThumbnail(
                imagePath = s.imagePath,
                targetWidthPx = 320,
                rotationDelta = item.rotationDelta
            )
        }
        if (bmp != null) {
            thumbCache.put(key, bmp)
        }
        return bmp
    }

    fun consumeError() {
        _state.update { it.copy(error = null) }
    }

    fun consumeLastPageWarning() {
        _state.update { it.copy(lastPageDeleteWarning = false) }
    }

    fun consumeSaved() {
        _state.update { it.copy(lastSavedFile = null) }
    }

    fun consumeExtracted() {
        _state.update { it.copy(lastExtractedFile = null) }
    }
}
