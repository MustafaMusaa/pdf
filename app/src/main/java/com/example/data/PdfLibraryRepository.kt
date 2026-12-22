package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PdfLibraryRepository(
    private val context: Context,
    val pdfEngine: PdfEngine
) {
    val libraryDir: File
        get() = File(context.filesDir, "pdf_library").apply { mkdirs() }

    private val thumbDir: File
        get() = File(context.cacheDir, "pdf_thumbnails").apply { mkdirs() }

    val cameraCacheDir: File
        get() = File(context.cacheDir, "camera_captures").apply { mkdirs() }

    val importCacheDir: File
        get() = File(context.cacheDir, "pdf_imports").apply { mkdirs() }

    private val _documents = MutableStateFlow<List<LibraryDocument>>(emptyList())
    val documents: StateFlow<List<LibraryDocument>> = _documents.asStateFlow()

    // In-memory LRU thumbnail cache capped at ~12 MB
    private val memoryCache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    private fun fileProviderAuthority(): String = "${context.packageName}.fileprovider"

    suspend fun refreshLibrary() = withContext(Dispatchers.IO) {
        val files = libraryDir.listFiles { file ->
            file.isFile && file.extension.equals("pdf", ignoreCase = true)
        }?.toList().orEmpty()

        val list = files.mapNotNull { file ->
            val pageCount = pdfEngine.inspectPdf(file).getOrDefault(0)
            LibraryDocument(
                id = file.absolutePath,
                fileName = file.name,
                filePath = file.absolutePath,
                sizeBytes = file.length(),
                lastModifiedMillis = file.lastModified(),
                pageCount = pageCount
            )
        }.sortedByDescending { it.lastModifiedMillis }

        _documents.value = list
    }

    fun generateUniqueFile(baseName: String): File {
        val sanitized = sanitizeFileName(baseName).removeSuffix(".pdf").trim()
            .ifEmpty { defaultTimestampName("PDF") }
        var candidate = File(libraryDir, "$sanitized.pdf")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(libraryDir, "${sanitized}_$counter.pdf")
            counter++
        }
        return candidate
    }

    fun defaultTimestampName(prefix: String): String {
        val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return "${prefix}_${sdf.format(Date())}"
    }

    fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .take(80)
    }

    /**
     * Copies a SAF/external PDF Uri into an internal temp file and validates it with PdfBox.
     * If the user selects an image file (MIME image/ or JPEG/PNG/WebP/HEIC signature),
     * it is converted into a single-page A4 PDF with clean white margins instead of failing
     * with a misleading "corrupted PDF" error.
     */
    suspend fun copyUriToTempPdf(uri: Uri): Result<Pair<File, String>> = withContext(Dispatchers.IO) {
        try {
            val rawName = resolveDisplayName(uri) ?: "${defaultTimestampName("Imported")}.pdf"
            val mimeType = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val destFile = File(importCacheDir, "imp_${System.nanoTime()}.pdf")

            if (mimeType.startsWith("image/")) {
                return@withContext convertImageUriToTempPdf(uri, rawName, destFile)
            }

            val rawCopy = File(importCacheDir, "raw_${System.nanoTime()}.tmp")
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(rawCopy).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
                true
            } ?: false
            if (!copied || !rawCopy.exists() || rawCopy.length() == 0L) {
                rawCopy.delete()
                return@withContext Result.failure(PdfError.FileNotFound)
            }

            if (isImageFileHeader(rawCopy)) {
                val res = pdfEngine.createPdfFromImages(
                    items = listOf(ImageDraftItem(uri = Uri.fromFile(rawCopy))),
                    outputFile = destFile,
                    pageSize = PageSizeOption.A4,
                    margin = MarginOption.NORMAL,
                    quality = QualityOption.HIGH
                )
                rawCopy.delete()
                return@withContext if (res.isSuccess) {
                    val pdfName = rawName.substringBeforeLast('.').ifBlank { defaultTimestampName("Image") } + ".pdf"
                    Result.success(destFile to pdfName)
                } else {
                    destFile.delete()
                    Result.failure(res.exceptionOrNull() ?: PdfError.UnreadableImage)
                }
            }

            if (!rawCopy.renameTo(destFile)) {
                rawCopy.copyTo(destFile, overwrite = true)
                rawCopy.delete()
            }

            val check = pdfEngine.inspectPdf(destFile)
            if (check.isFailure) {
                destFile.delete()
                return@withContext Result.failure(check.exceptionOrNull() ?: PdfError.CorruptedFile)
            }
            Result.success(destFile to rawName)
        } catch (e: OutOfMemoryError) {
            Result.failure(PdfError.OutOfMemory)
        } catch (e: Throwable) {
            Result.failure(PdfError.Unexpected(e.localizedMessage))
        }
    }

    private suspend fun convertImageUriToTempPdf(
        uri: Uri,
        rawName: String,
        destFile: File
    ): Result<Pair<File, String>> {
        val res = pdfEngine.createPdfFromImages(
            items = listOf(ImageDraftItem(uri = uri)),
            outputFile = destFile,
            pageSize = PageSizeOption.A4,
            margin = MarginOption.NORMAL,
            quality = QualityOption.HIGH
        )
        return if (res.isSuccess) {
            val pdfName = rawName.substringBeforeLast('.').ifBlank { defaultTimestampName("Image") } + ".pdf"
            Result.success(destFile to pdfName)
        } else {
            destFile.delete()
            Result.failure(res.exceptionOrNull() ?: PdfError.UnreadableImage)
        }
    }

    private fun isImageFileHeader(file: File): Boolean {
        return runCatching {
            val header = ByteArray(12)
            val read = file.inputStream().use { it.read(header) }
            if (read < 4) return@runCatching false
            // JPEG: FF D8 FF
            val isJpeg = header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()
            // PNG: 89 50 4E 47
            val isPng = header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
                header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()
            // GIF: 47 49 46
            val isGif = header[0] == 0x47.toByte() && header[1] == 0x49.toByte() && header[2] == 0x46.toByte()
            // BMP: 42 4D
            val isBmp = header[0] == 0x42.toByte() && header[1] == 0x4D.toByte()
            // WebP: RIFF....WEBP
            val isWebp = read >= 12 &&
                header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
                header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
            // HEIC / HEIF / AVIF ISO-BMFF: ....ftyp
            val isFtyp = read >= 12 &&
                header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
            isJpeg || isPng || isGif || isBmp || isWebp || isFtyp
        }.getOrDefault(false)
    }

    /**
     * Imports a PDF Uri directly into the Library folder (never modifies original external file).
     */
    suspend fun importPdfToLibrary(uri: Uri, prefix: String = "Imported"): Result<LibraryDocument> =
        withContext(Dispatchers.IO) {
            val copied = copyUriToTempPdf(uri)
            if (copied.isFailure) {
                return@withContext Result.failure(copied.exceptionOrNull() ?: PdfError.CorruptedFile)
            }
            val (tempFile, displayName) = copied.getOrThrow()
            val cleanBase = displayName.removeSuffix(".pdf").ifBlank { defaultTimestampName(prefix) }
            val finalFile = generateUniqueFile(cleanBase)
            try {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
                val pageCount = pdfEngine.inspectPdf(finalFile).getOrDefault(0)
                refreshLibrary()
                Result.success(
                    LibraryDocument(
                        id = finalFile.absolutePath,
                        fileName = finalFile.name,
                        filePath = finalFile.absolutePath,
                        sizeBytes = finalFile.length(),
                        lastModifiedMillis = finalFile.lastModified(),
                        pageCount = pageCount
                    )
                )
            } catch (e: Throwable) {
                tempFile.delete()
                finalFile.delete()
                Result.failure(PdfError.Unexpected(e.localizedMessage))
            }
        }

    /**
     * Copies a scanned PDF URI from ML Kit Document Scanner into persistent library storage.
     */
    suspend fun saveScannedPdf(uri: Uri): Result<LibraryDocument> =
        importPdfToLibrary(uri, prefix = "Scan")

    /**
     * Copies an image URI (Photo Picker or Camera) into a local cache file so PdfBox/Editor keeps access
     * even after temporary permission grants expire.
     */
    suspend fun copyImageUriToCache(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        try {
            val dest = File(cameraCacheDir, "img_${System.nanoTime()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: return@withContext Result.failure(PdfError.FileNotFound)
            Result.success(dest)
        } catch (e: Throwable) {
            Result.failure(PdfError.Unexpected(e.localizedMessage))
        }
    }

    fun createCameraCaptureFileAndUri(): Pair<File, Uri> {
        val file = File(cameraCacheDir, "cam_${System.currentTimeMillis()}.jpg")
        file.parentFile?.mkdirs()
        val uri = FileProvider.getUriForFile(context, fileProviderAuthority(), file)
        return file to uri
    }

    suspend fun renameDocument(doc: LibraryDocument, newRawName: String): Result<LibraryDocument> =
        withContext(Dispatchers.IO) {
            val src = File(doc.filePath)
            if (!src.exists()) return@withContext Result.failure(PdfError.FileNotFound)
            val sanitized = sanitizeFileName(newRawName).removeSuffix(".pdf").trim()
            if (sanitized.isEmpty()) return@withContext Result.failure(PdfError.Unexpected("Empty name"))
            val targetName = "$sanitized.pdf"
            if (targetName == doc.fileName) return@withContext Result.success(doc)
            val target = if (File(libraryDir, targetName).exists()) {
                generateUniqueFile(sanitized)
            } else {
                File(libraryDir, targetName)
            }
            if (!src.renameTo(target)) {
                return@withContext Result.failure(PdfError.Unexpected("Rename failed"))
            }
            invalidateThumbnail(doc.filePath)
            refreshLibrary()
            Result.success(
                doc.copy(
                    id = target.absolutePath,
                    fileName = target.name,
                    filePath = target.absolutePath,
                    lastModifiedMillis = target.lastModified()
                )
            )
        }

    suspend fun deleteDocument(doc: LibraryDocument): Result<Unit> = withContext(Dispatchers.IO) {
        val file = File(doc.filePath)
        val deleted = !file.exists() || file.delete()
        invalidateThumbnail(doc.filePath)
        refreshLibrary()
        if (deleted) Result.success(Unit) else Result.failure(PdfError.Unexpected("Delete failed"))
    }

    /**
     * Shares a PDF file via FileProvider using the system share sheet.
     */
    fun buildShareIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, fileProviderAuthority(), file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Opens a PDF file in an external viewer app via FileProvider.
     */
    fun buildExternalViewIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, fileProviderAuthority(), file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/pdf")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Saves a library PDF to the public Downloads folder on Android 10+ using MediaStore (zero permissions!).
     * Returns true if saved directly via MediaStore, false if caller should launch SAF CreateDocument (API 24-28).
     */
    suspend fun saveToDownloads(file: File): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext Result.failure(PdfError.FileNotFound)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext Result.success(false)
        }
        try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PDF Studio")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: return@withContext Result.failure(PdfError.Unexpected("MediaStore insert failed"))

            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: return@withContext Result.failure(PdfError.Unexpected("Output stream null"))

            val doneValues = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, doneValues, null, null)
            Result.success(true)
        } catch (e: Throwable) {
            Result.failure(PdfError.Unexpected(e.localizedMessage))
        }
    }

    suspend fun copyFileToUri(sourceFile: File, targetUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: return@withContext Result.failure(PdfError.Unexpected("Output stream null"))
                Result.success(Unit)
            } catch (e: Throwable) {
                Result.failure(PdfError.Unexpected(e.localizedMessage))
            }
        }

    suspend fun getLibraryThumbnail(doc: LibraryDocument): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${doc.filePath}_${doc.lastModifiedMillis}_${doc.sizeBytes}"
        memoryCache.get(key)?.let { return@withContext it }

        val cacheFile = File(thumbDir, "lib_${key.hashCode()}.jpg")
        if (cacheFile.exists()) {
            BitmapFactory.decodeFile(cacheFile.absolutePath)?.let { bmp ->
                memoryCache.put(key, bmp)
                return@withContext bmp
            }
        }

        val rendered = pdfEngine.renderPdfPageBitmap(
            file = File(doc.filePath),
            pageIndex = 0,
            targetWidthPx = 300
        ) ?: return@withContext null

        runCatching {
            FileOutputStream(cacheFile).use { out ->
                rendered.compress(Bitmap.CompressFormat.JPEG, 78, out)
            }
        }
        memoryCache.put(key, rendered)
        rendered
    }

    fun invalidateThumbnail(filePath: String) {
        val keys = memoryCache.snapshot().keys.filter { it.startsWith(filePath) }
        keys.forEach { memoryCache.remove(it) }
    }

    suspend fun clearCaches(): Long = withContext(Dispatchers.IO) {
        memoryCache.evictAll()
        var freed = 0L
        listOf(thumbDir, importCacheDir, cameraCacheDir).forEach { dir ->
            dir.listFiles()?.forEach { f ->
                freed += f.length()
                f.delete()
            }
        }
        freed
    }

    suspend fun calculateStorageUsageBytes(): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val libraryBytes = libraryDir.listFiles()?.sumOf { it.length() } ?: 0L
        val cacheBytes = listOf(thumbDir, importCacheDir, cameraCacheDir)
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .sumOf { it.length() }
        libraryBytes to cacheBytes
    }

    fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }
}
