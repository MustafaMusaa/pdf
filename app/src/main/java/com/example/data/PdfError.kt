package com.example.data

sealed class PdfError : Exception() {
    data object PasswordProtected : PdfError()
    data object CorruptedFile : PdfError()
    data object UnreadableImage : PdfError()
    data object EmptyDocument : PdfError()
    data object FileNotFound : PdfError()
    data object MinimumMergeCount : PdfError()
    data object OutOfMemory : PdfError()
    data class Unexpected(val detail: String?) : PdfError()
}
