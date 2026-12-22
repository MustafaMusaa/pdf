package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure offline PDF engine backed by PdfBox-Android for lossless vector/text operations
 * and Android PdfRenderer for crisp thumbnails and page previews.
 *
 * Uses MemoryUsageSetting.setupTempFileOnly() to keep large PDFs off the Java heap.
 */
class PdfEngine(private val context: Context) {

    companion object {
        const val A4_WIDTH_PT = 595.28f
        const val A4_HEIGHT_PT = 841.89f
        const val MAX_IMAGE_PDF_POINTS = 1440f
    }

    private fun memorySetting(): MemoryUsageSetting {
        val tempDir = File(context.cacheDir, "pdfbox_scratch").apply { mkdirs() }
        return MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir)
    }

    /**
     * Validates a PDF file and returns its page count using PdfBox-Android.
     * Distinguishes password-protected vs corrupted PDFs.
     */
    suspend fun inspectPdf(file: File): Result<Int> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) {
            return@withContext Result.failure(PdfError.CorruptedFile)
        }
        try {
            PDDocument.load(file, memorySetting()).use { doc ->
                if (doc.isEncrypted) {
                    return@withContext Result.failure(PdfError.PasswordProtected)
                }
                val count = doc.numberOfPages
                if (count <= 0) {
                    return@withContext Result.failure(PdfError.EmptyDocument)
                }
                Result.success(count)
            }
        } catch (e: OutOfMemoryError) {
            Result.failure(PdfError.OutOfMemory)
        } catch (e: IOException) {
            Result.failure(mapPdfException(e))
        } catch (e: Throwable) {
            Result.failure(mapPdfException(e))
        }
    }

    /**
     * Reads initial EditorPageItems (with original page rotation) from a PDF file.
     */
    suspend fun readEditorPages(file: File): Result<List<EditorPageItem>> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) {
            return@withContext Result.failure(PdfError.CorruptedFile)
        }
        try {
            PDDocument.load(file, memorySetting()).use { doc ->
                if (doc.isEncrypted) {
                    return@withContext Result.failure(PdfError.PasswordProtected)
                }
                val pages = (0 until doc.numberOfPages).map { index ->
                    val page = doc.getPage(index)
                    EditorPageItem(
                        source = PageSource.PdfPage(
                            filePath = file.absolutePath,
                            pageIndex = index,
                            originalRotation = normalizeRotation(page.rotation)
                        )
                    )
                }
                if (pages.isEmpty()) {
                    Result.failure(PdfError.EmptyDocument)
                } else {
                    Result.success(pages)
                }
            }
        } catch (e: OutOfMemoryError) {
            Result.failure(PdfError.OutOfMemory)
        } catch (e: Throwable) {
            Result.failure(mapPdfException(e))
        }
    }

    /**
     * Converts multiple images to a single PDF file without OOM using subsampled decoding,
     * EXIF rotation normalization, and JPEG streaming.
     */
    suspend fun createPdfFromImages(
        items: List<ImageDraftItem>,
        outputFile: File,
        pageSize: PageSizeOption,
        margin: MarginOption,
        quality: QualityOption,
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) {
            return@withContext Result.failure(PdfError.EmptyDocument)
        }
        val tmpFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
        var document: PDDocument? = null
        try {
            document = PDDocument(memorySetting())
            val total = items.size.toFloat()
            items.forEachIndexed { index, item ->
                val processedBitmap = decodeAndTransformBitmap(
                    uri = item.uri,
                    maxDimensionPx = quality.maxDimensionPx,
                    extraRotationDegrees = item.rotationDegrees
                ) ?: throw PdfError.UnreadableImage

                try {
                    val imgW = processedBitmap.width.toFloat()
                    val imgH = processedBitmap.height.toFloat()
                    val marginPt = margin.points

                    val rect = when (pageSize) {
                        PageSizeOption.A4 -> {
                            if (imgW > imgH) PDRectangle(A4_HEIGHT_PT, A4_WIDTH_PT)
                            else PDRectangle(A4_WIDTH_PT, A4_HEIGHT_PT)
                        }
                        PageSizeOption.ORIGINAL -> {
                            val baseScale = if (max(imgW, imgH) > MAX_IMAGE_PDF_POINTS) {
                                MAX_IMAGE_PDF_POINTS / max(imgW, imgH)
                            } else {
                                1f
                            }
                            PDRectangle(
                                imgW * baseScale + marginPt * 2f,
                                imgH * baseScale + marginPt * 2f
                            )
                        }
                    }

                    val page = PDPage(rect)
                    document.addPage(page)

                    val jpegBytes = encodeBitmapAsOpaqueJpeg(processedBitmap, quality.jpegQuality)
                    val pdImage = JPEGFactory.createFromStream(
                        document,
                        ByteArrayInputStream(jpegBytes)
                    )

                    val availW = (rect.width - marginPt * 2f).coerceAtLeast(1f)
                    val availH = (rect.height - marginPt * 2f).coerceAtLeast(1f)
                    val scale = min(availW / imgW, availH / imgH)
                    val drawW = imgW * scale
                    val drawH = imgH * scale
                    val drawX = (rect.width - drawW) / 2f
                    val drawY = (rect.height - drawH) / 2f

                    PDPageContentStream(document, page).use { stream ->
                        stream.drawImage(pdImage, drawX, drawY, drawW, drawH)
                    }
                } finally {
                    if (!processedBitmap.isRecycled) {
                        processedBitmap.recycle()
                    }
                }
                onProgress((index + 1) / total)
            }
            outputFile.parentFile?.mkdirs()
            document.save(tmpFile)
            document.close()
            document = null
            atomicReplace(tmpFile, outputFile)
            Result.success(outputFile)
        } catch (e: OutOfMemoryError) {
            tmpFile.delete()
            Result.failure(PdfError.OutOfMemory)
        } catch (e: Throwable) {
            tmpFile.delete()
            Result.failure(mapPdfException(e))
        } finally {
            runCatching { document?.close() }
        }
    }

    /**
     * Merges multiple PDF files losslessly using PdfBox-Android importPage so text remains selectable.
     */
    suspend fun mergePdfs(
        sourceFiles: List<File>,
        outputFile: File,
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        if (sourceFiles.size < 2) {
            return@withContext Result.failure(PdfError.MinimumMergeCount)
        }
        val tmpFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
        val openDocs = mutableListOf<PDDocument>()
        var outDoc: PDDocument? = null
        try {
            outDoc = PDDocument(memorySetting())
            var totalPages = 0
            sourceFiles.forEach { file ->
                if (!file.exists() || file.length() == 0L) throw PdfError.CorruptedFile
                val doc = PDDocument.load(file, memorySetting())
                if (doc.isEncrypted) {
                    doc.close()
                    throw PdfError.PasswordProtected
                }
                openDocs.add(doc)
                totalPages += doc.numberOfPages
            }
            if (totalPages == 0) throw PdfError.EmptyDocument

            var donePages = 0
            openDocs.forEach { srcDoc ->
                for (i in 0 until srcDoc.numberOfPages) {
                    outDoc.importPage(srcDoc.getPage(i))
                    donePages++
                    onProgress(donePages.toFloat() / totalPages.toFloat())
                }
            }

            outputFile.parentFile?.mkdirs()
            outDoc.save(tmpFile)
            outDoc.close()
            outDoc = null
            openDocs.forEach { runCatching { it.close() } }
            openDocs.clear()
            atomicReplace(tmpFile, outputFile)
            Result.success(outputFile)
        } catch (e: OutOfMemoryError) {
            tmpFile.delete()
            Result.failure(PdfError.OutOfMemory)
        } catch (e: Throwable) {
            tmpFile.delete()
            Result.failure(mapPdfException(e))
        } finally {
            runCatching { outDoc?.close() }
            openDocs.forEach { runCatching { it.close() } }
        }
    }

    /**
     * Assembles a PDF document from EditorPageItems losslessly for PDF pages (keeping vector text)
     * and embeds any newly added image/camera pages cleanly.
     * Supports independent rotations even when a page is duplicated.
     */
    suspend fun assembleEditedPdf(
        pages: List<EditorPageItem>,
        outputFile: File,
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) {
            return@withContext Result.failure(PdfError.EmptyDocument)
        }
        val tmpFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
        val openSourceDocs = mutableMapOf<String, PDDocument>()
        var outDoc: PDDocument? = null
        try {
            outDoc = PDDocument(memorySetting())
            val total = pages.size.toFloat()

            pages.forEachIndexed { idx, item ->
                when (val source = item.source) {
                    is PageSource.PdfPage -> {
                        val srcDoc = openSourceDocs.getOrPut(source.filePath) {
                            val file = File(source.filePath)
                            if (!file.exists()) throw PdfError.FileNotFound
                            val loaded = PDDocument.load(file, memorySetting())
                            if (loaded.isEncrypted) {
                                loaded.close()
                                throw PdfError.PasswordProtected
                            }
                            loaded
                        }
                        if (source.pageIndex !in 0 until srcDoc.numberOfPages) {
                            throw PdfError.CorruptedFile
                        }
                        val srcPage = srcDoc.getPage(source.pageIndex)
                        val clonedDict = com.tom_roush.pdfbox.cos.COSDictionary(srcPage.cosObject)
                        clonedDict.removeItem(com.tom_roush.pdfbox.cos.COSName.PARENT)
                        val targetPage = outDoc.importPage(PDPage(clonedDict))
                        targetPage.rotation = normalizeRotation(source.originalRotation + item.rotationDelta)
                    }
                    is PageSource.ImagePage -> {
                        val imgFile = File(source.imagePath)
                        if (!imgFile.exists()) throw PdfError.FileNotFound
                        val bitmap = decodeAndTransformBitmap(
                            uri = Uri.fromFile(imgFile),
                            maxDimensionPx = QualityOption.HIGH.maxDimensionPx,
                            extraRotationDegrees = item.rotationDelta
                        ) ?: throw PdfError.UnreadableImage
                        try {
                            val imgW = bitmap.width.toFloat()
                            val imgH = bitmap.height.toFloat()
                            val rect = if (imgW > imgH) {
                                PDRectangle(A4_HEIGHT_PT, A4_WIDTH_PT)
                            } else {
                                PDRectangle(A4_WIDTH_PT, A4_HEIGHT_PT)
                            }
                            val page = PDPage(rect)
                            outDoc.addPage(page)

                            val jpegBytes = encodeBitmapAsOpaqueJpeg(bitmap, 88)
                            val pdImage = JPEGFactory.createFromStream(
                                outDoc,
                                ByteArrayInputStream(jpegBytes)
                            )
                            val marginPt = MarginOption.NORMAL.points
                            val availW = (rect.width - marginPt * 2f).coerceAtLeast(1f)
                            val availH = (rect.height - marginPt * 2f).coerceAtLeast(1f)
                            val scale = min(availW / imgW, availH / imgH)
                            val drawW = imgW * scale
                            val drawH = imgH * scale
                            val drawX = (rect.width - drawW) / 2f
                            val drawY = (rect.height - drawH) / 2f
                            PDPageContentStream(outDoc, page).use { stream ->
                                stream.drawImage(pdImage, drawX, drawY, drawW, drawH)
                            }
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    }
                }
                onProgress((idx + 1) / total)
            }

            outputFile.parentFile?.mkdirs()
            outDoc.save(tmpFile)
            outDoc.close()
            outDoc = null
            openSourceDocs.values.forEach { runCatching { it.close() } }
            openSourceDocs.clear()

            atomicReplace(tmpFile, outputFile)
            Result.success(outputFile)
        } catch (e: OutOfMemoryError) {
            tmpFile.delete()
            Result.failure(PdfError.OutOfMemory)
        } catch (e: Throwable) {
            tmpFile.delete()
            Result.failure(mapPdfException(e))
        } finally {
            runCatching { outDoc?.close() }
            openSourceDocs.values.forEach { runCatching { it.close() } }
        }
    }

    /**
     * Renders a single PDF page to a Bitmap using Android's PdfRenderer.
     * Safe against OOM by scaling cleanly to targetWidthPx.
     */
    suspend fun renderPdfPageBitmap(
        file: File,
        pageIndex: Int,
        targetWidthPx: Int = 360,
        rotationDelta: Int = 0
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) return@withContext null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        var page: PdfRenderer.Page? = null
        try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            if (pageIndex !in 0 until renderer.pageCount) return@withContext null
            page = renderer.openPage(pageIndex)
            val aspect = if (page.width > 0) page.height.toFloat() / page.width.toFloat() else 1.414f
            val w = targetWidthPx.coerceIn(120, 2048)
            val h = (w * aspect).roundToInt().coerceIn(120, 2896)
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            raw.eraseColor(android.graphics.Color.WHITE)
            page.render(raw, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            page.close()
            page = null

            val rot = normalizeRotation(rotationDelta)
            if (rot == 0) {
                raw
            } else {
                val matrix = Matrix().apply { postRotate(rot.toFloat()) }
                val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                if (rotated !== raw) raw.recycle()
                rotated
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { page?.close() }
            runCatching { renderer?.close() }
            runCatching { pfd?.close() }
        }
    }

    /**
     * Renders an image file thumbnail safely with subsampling and EXIF rotation.
     */
    suspend fun renderImageThumbnail(
        imagePath: String,
        targetWidthPx: Int = 360,
        rotationDelta: Int = 0
    ): Bitmap? = withContext(Dispatchers.IO) {
        val file = File(imagePath)
        if (!file.exists()) return@withContext null
        runCatching {
            decodeAndTransformBitmap(
                uri = Uri.fromFile(file),
                maxDimensionPx = targetWidthPx.coerceIn(120, 1200),
                extraRotationDegrees = rotationDelta
            )
        }.getOrNull()
    }

    /**
     * Flattens alpha onto solid white paper background before JPEG compression
     * so transparent PNG/WebP screenshots never turn black inside PDF pages.
     */
    private fun encodeBitmapAsOpaqueJpeg(source: Bitmap, quality: Int): ByteArray {
        val target = if (source.hasAlpha()) {
            val flattened = Bitmap.createBitmap(
                source.width,
                source.height,
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(flattened)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(source, 0f, 0f, null)
            flattened
        } else {
            source
        }
        return try {
            ByteArrayOutputStream().use { baos ->
                target.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 98), baos)
                baos.toByteArray()
            }
        } finally {
            if (target !== source && !target.isRecycled) {
                target.recycle()
            }
        }
    }

    /**
     * Decodes a Bitmap from any content:// or file:// Uri by copying to a local temp file ONCE
     * (avoiding multi-open stream bugs from Photo Picker / Cloud gallery providers),
     * using ImageDecoder on API 28+ (native HEIC/HEIF/WebP/AVIF + auto EXIF orientation)
     * with a BitmapFactory + ExifInterface fallback on API 24-27.
     */
    fun decodeAndTransformBitmap(
        uri: Uri,
        maxDimensionPx: Int,
        extraRotationDegrees: Int
    ): Bitmap? {
        var tempFile: File? = null
        val localFile: File = if (uri.scheme == "file" && uri.path != null) {
            File(uri.path!!)
        } else {
            val created = File(context.cacheDir, "img_dec_${System.nanoTime()}.tmp")
            val copied = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    created.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                    true
                } ?: false
            }.getOrDefault(false)
            if (!copied || !created.exists() || created.length() == 0L) {
                created.delete()
                return null
            }
            tempFile = created
            created
        }

        try {
            if (!localFile.exists() || localFile.length() == 0L) return null

            var appliedExifInDecoder = false
            val baseBitmap: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    val source = ImageDecoder.createSource(localFile)
                    val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                        val w = info.size.width
                        val h = info.size.height
                        val longest = max(w, h)
                        if (longest > maxDimensionPx && longest > 0) {
                            val ratio = maxDimensionPx.toFloat() / longest.toFloat()
                            decoder.setTargetSize(
                                (w * ratio).roundToInt().coerceAtLeast(1),
                                (h * ratio).roundToInt().coerceAtLeast(1)
                            )
                        }
                    }
                    appliedExifInDecoder = true
                    decoded
                }.getOrNull()
            } else {
                null
            } ?: decodeWithBitmapFactory(localFile, maxDimensionPx)

            if (baseBitmap == null) return null

            val exifRotation = if (appliedExifInDecoder) 0 else readExifRotation(localFile)
            val totalRotation = normalizeRotation(exifRotation + extraRotationDegrees)

            val maxSide = max(baseBitmap.width, baseBitmap.height).toFloat()
            val scale = if (maxSide > maxDimensionPx) maxDimensionPx / maxSide else 1f

            if (totalRotation == 0 && scale >= 0.99f) {
                return baseBitmap
            }

            val matrix = Matrix().apply {
                if (scale < 0.99f) postScale(scale, scale)
                if (totalRotation != 0) postRotate(totalRotation.toFloat())
            }
            val transformed = Bitmap.createBitmap(
                baseBitmap,
                0,
                0,
                baseBitmap.width,
                baseBitmap.height,
                matrix,
                true
            )
            if (transformed !== baseBitmap) {
                baseBitmap.recycle()
            }
            return transformed
        } finally {
            tempFile?.delete()
        }
    }

    private fun decodeWithBitmapFactory(file: File, maxDimensionPx: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sampleSize = 1
        while (max(srcW / sampleSize, srcH / sampleSize) > maxDimensionPx * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }

    private fun readExifRotation(file: File): Int {
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            when (exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
    }

    private fun atomicReplace(tmpFile: File, targetFile: File) {
        if (targetFile.exists()) {
            targetFile.delete()
        }
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
        }
    }

    private fun normalizeRotation(degrees: Int): Int {
        val mod = degrees % 360
        return if (mod < 0) mod + 360 else mod
    }

    private fun mapPdfException(t: Throwable): PdfError {
        if (t is PdfError) return t
        val className = t::class.java.simpleName
        val message = t.message.orEmpty().lowercase()
        return when {
            className.contains("InvalidPassword", ignoreCase = true) ||
                message.contains("password") ||
                message.contains("encrypted") ||
                message.contains("decrypt") -> PdfError.PasswordProtected
            t is OutOfMemoryError -> PdfError.OutOfMemory
            message.contains("header") ||
                message.contains("eof") ||
                message.contains("corrupt") ||
                message.contains("xref") ||
                message.contains("expected") ||
                message.contains("end-of-file") -> PdfError.CorruptedFile
            else -> PdfError.Unexpected(t.localizedMessage)
        }
    }
}
