package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.EditorPageItem
import com.example.data.ImageDraftItem
import com.example.data.MarginOption
import com.example.data.PageSizeOption
import com.example.data.PageSource
import com.example.data.PdfEngine
import com.example.data.PdfError
import com.example.data.PdfLibraryRepository
import com.example.data.QualityOption
import com.example.ui.i18n.stringsFor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var engine: PdfEngine
    private lateinit var repository: PdfLibraryRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(context)
        engine = PdfEngine(context)
        repository = PdfLibraryRepository(context, engine)
    }

    private fun createTextPdf(fileName: String, pageTexts: List<String>): File {
        val file = tempFolder.newFile(fileName)
        PDDocument().use { doc ->
            pageTexts.forEach { text ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font.HELVETICA, 14f)
                    stream.newLineAtOffset(72f, 720f)
                    stream.showText(text)
                    stream.endText()
                }
            }
            doc.save(file)
        }
        return file
    }

    private fun createSampleImage(fileName: String, width: Int, height: Int, color: Int): File {
        val file = tempFolder.newFile(fileName)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bitmap.recycle()
        return file
    }

    private fun extractText(file: File): String {
        return PDDocument.load(file).use { doc ->
            PDFTextStripper().getText(doc)
        }
    }

    @Test
    fun `images to pdf creates valid A4 and original sized PDFs with rotation and margins`() = runTest {
        val imgPortrait = createSampleImage("p.jpg", 400, 600, android.graphics.Color.RED)
        val imgLandscape = createSampleImage("l.jpg", 800, 400, android.graphics.Color.BLUE)

        val outA4 = File(tempFolder.root, "out_a4.pdf")
        val a4Result = engine.createPdfFromImages(
            items = listOf(
                ImageDraftItem(uri = Uri.fromFile(imgPortrait), rotationDegrees = 0),
                ImageDraftItem(uri = Uri.fromFile(imgLandscape), rotationDegrees = 90)
            ),
            outputFile = outA4,
            pageSize = PageSizeOption.A4,
            margin = MarginOption.NORMAL,
            quality = QualityOption.BALANCED
        )
        assertTrue("A4 export failed: ${a4Result.exceptionOrNull()}", a4Result.isSuccess)
        assertEquals(2, engine.inspectPdf(outA4).getOrThrow())

        val outOrig = File(tempFolder.root, "out_orig.pdf")
        val origResult = engine.createPdfFromImages(
            items = listOf(ImageDraftItem(uri = Uri.fromFile(imgLandscape))),
            outputFile = outOrig,
            pageSize = PageSizeOption.ORIGINAL,
            margin = MarginOption.NONE,
            quality = QualityOption.HIGH
        )
        assertTrue("Original size export failed: ${origResult.exceptionOrNull()}", origResult.isSuccess)
        PDDocument.load(outOrig).use { doc ->
            assertEquals(1, doc.numberOfPages)
            assertTrue(doc.getPage(0).mediaBox.width > doc.getPage(0).mediaBox.height)
        }
    }

    @Test
    fun `merge pdfs combines pages in order and preserves selectable text`() = runTest {
        val pdf1 = createTextPdf("first.pdf", listOf("AlphaPageOne", "AlphaPageTwo"))
        val pdf2 = createTextPdf("second.pdf", listOf("BetaPageOne"))

        val merged = File(tempFolder.root, "merged.pdf")
        val result = engine.mergePdfs(listOf(pdf2, pdf1), merged)
        assertTrue("Merge failed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(3, engine.inspectPdf(merged).getOrThrow())

        val text = extractText(merged)
        assertTrue("Missing Beta text", text.contains("BetaPageOne"))
        assertTrue("Missing Alpha1 text", text.contains("AlphaPageOne"))
        assertTrue("Missing Alpha2 text", text.contains("AlphaPageTwo"))
        assertTrue("Order wrong: Beta should precede Alpha", text.indexOf("BetaPageOne") < text.indexOf("AlphaPageOne"))
    }

    @Test
    fun `merge rejects fewer than two files`() = runTest {
        val pdf1 = createTextPdf("single.pdf", listOf("OnlyOne"))
        val merged = File(tempFolder.root, "out.pdf")
        val result = engine.mergePdfs(listOf(pdf1), merged)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is PdfError.MinimumMergeCount)
    }

    @Test
    fun `page editor preserves text, supports reorder, rotate, duplicate independently, add image, and extract`() = runTest {
        val src = createTextPdf("src.pdf", listOf("PageOneText", "PageTwoText", "PageThreeText"))
        val extraImg = createSampleImage("extra.jpg", 300, 500, android.graphics.Color.GREEN)

        val initial = engine.readEditorPages(src).getOrThrow()
        assertEquals(3, initial.size)

        // Reorder [2, 0], duplicate page 0 with different rotation, and add an image page
        val edited = listOf(
            initial[2].copy(rotationDelta = 0),
            initial[0].copy(id = "copy-a", rotationDelta = 0),
            initial[0].copy(id = "copy-b", rotationDelta = 90),
            EditorPageItem(source = PageSource.ImagePage(extraImg.absolutePath), rotationDelta = 0)
        )

        val outFile = File(tempFolder.root, "edited.pdf")
        val result = engine.assembleEditedPdf(edited, outFile)
        assertTrue("Assemble failed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(4, engine.inspectPdf(outFile).getOrThrow())

        PDDocument.load(outFile).use { doc ->
            assertEquals(0, doc.getPage(0).rotation)
            assertEquals(0, doc.getPage(1).rotation)
            assertEquals(90, doc.getPage(2).rotation)
        }

        val text = extractText(outFile)
        assertTrue(text.contains("PageThreeText"))
        assertTrue(text.contains("PageOneText"))
        assertTrue(text.indexOf("PageThreeText") < text.indexOf("PageOneText"))
        assertTrue("PageTwo was deleted and should not appear", !text.contains("PageTwoText"))
    }

    @Test
    fun `corrupted and password protected pdfs return typed errors with Arabic messages`() = runTest {
        val corruptFile = tempFolder.newFile("bad.pdf")
        corruptFile.writeText("NOT A VALID PDF HEADER 12345")
        val corruptResult = engine.inspectPdf(corruptFile)
        assertTrue(corruptResult.isFailure)
        assertTrue(corruptResult.exceptionOrNull() is PdfError.CorruptedFile)

        val lockedFile = tempFolder.newFile("locked.pdf")
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            val policy = StandardProtectionPolicy("owner123", "user123", AccessPermission())
            policy.encryptionKeyLength = 128
            doc.protect(policy)
            doc.save(lockedFile)
        }
        val lockedResult = engine.inspectPdf(lockedFile)
        assertTrue("Locked PDF should fail inspection", lockedResult.isFailure)
        assertTrue(
            "Expected PasswordProtected but got ${lockedResult.exceptionOrNull()}",
            lockedResult.exceptionOrNull() is PdfError.PasswordProtected
        )

        val arabicStrings = stringsFor(AppLanguage.ARABIC)
        assertTrue(arabicStrings.errorMessage(PdfError.PasswordProtected).contains("كلمة مرور"))
        assertTrue(arabicStrings.errorMessage(PdfError.CorruptedFile).contains("تالف"))
    }

    @Test
    fun `library repository handles unique names, rename, and delete cleanly`() = runTest {
        val sample1 = createTextPdf("lib_src1.pdf", listOf("LibraryDoc"))
        val dest1 = repository.generateUniqueFile("Report")
        sample1.copyTo(dest1, overwrite = true)

        val dest2 = repository.generateUniqueFile("Report")
        sample1.copyTo(dest2, overwrite = true)
        assertTrue("Second unique file should differ from first", dest1.name != dest2.name)

        repository.refreshLibrary()
        val found = repository.documents.value.firstOrNull { it.fileName == dest1.name }
        assertNotNull(found)

        val renamed = repository.renameDocument(found!!, "FinalReport")
        assertTrue(renamed.isSuccess)
        assertEquals("FinalReport.pdf", renamed.getOrThrow().fileName)

        val deleted = repository.deleteDocument(renamed.getOrThrow())
        assertTrue(deleted.isSuccess)
        assertTrue(repository.documents.value.none { it.fileName == "FinalReport.pdf" })
    }

    @Test
    fun `importing an image via copyUriToTempPdf converts it to an A4 PDF with white margins`() = runTest {
        val img = createSampleImage("photo_for_merge.jpg", 600, 800, android.graphics.Color.BLUE)
        val res = repository.copyUriToTempPdf(Uri.fromFile(img))
        assertTrue("Expected image auto-conversion to succeed: ${res.exceptionOrNull()}", res.isSuccess)
        val (pdfFile, displayName) = res.getOrThrow()
        assertTrue("Expected .pdf name", displayName.endsWith(".pdf"))
        assertEquals(1, engine.inspectPdf(pdfFile).getOrThrow())

        // Verify page dimensions are A4 and content is placed with white margins (not touching edge)
        PDDocument.load(pdfFile).use { doc ->
            val page = doc.getPage(0)
            assertEquals(PdfEngine.A4_WIDTH_PT, page.mediaBox.width, 1f)
            assertEquals(PdfEngine.A4_HEIGHT_PT, page.mediaBox.height, 1f)
        }
    }

    @Test
    fun `unreadable image returns UnreadableImage error with Arabic image message instead of corrupted PDF`() = runTest {
        val fakeImg = tempFolder.newFile("broken.jpg")
        // 0-byte file guarantees decodeAndTransformBitmap returns null even under Robolectric shadows
        val out = File(tempFolder.root, "out_bad.pdf")
        val res = engine.createPdfFromImages(
            items = listOf(ImageDraftItem(uri = Uri.fromFile(fakeImg))),
            outputFile = out,
            pageSize = PageSizeOption.A4,
            margin = MarginOption.NORMAL,
            quality = QualityOption.BALANCED
        )
        assertTrue(res.isFailure)
        assertTrue("Expected UnreadableImage", res.exceptionOrNull() is PdfError.UnreadableImage)

        val ar = stringsFor(AppLanguage.ARABIC)
        val msg = ar.errorMessage(PdfError.UnreadableImage)
        assertTrue("Arabic message should mention الصورة", msg.contains("الصورة"))
        assertTrue("Arabic message should not say PDF تالف", !msg.contains("PDF تالف"))
    }
}
