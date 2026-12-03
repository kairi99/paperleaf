// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import io.github.kairi99.scanner.imaging.render.paperSizeForRegion
import io.github.kairi99.scanner.ocr.OcrService
import io.github.kairi99.scanner.render.PageRenderer
import io.github.kairi99.scanner.storage.StoredPage
import java.io.File
import java.io.OutputStream
import java.security.SecureRandom

/**
 * [PdfSink] on PdfBox-Android. JPEG bytes go into the PDF as they are (no re-encoding); the text is Helvetica, WinAnsi, invisible.
 * The document keeps its streams in temporary files in [tempDir] (MemoryUsageSetting.setupTempFileOnly), not in RAM; they are
 * deleted by [close]. Pass the export session folder.
 */
class PdfBoxSink(tempDir: File) : PdfSink {
    private val doc = PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir))
    private val font = PDType1Font.HELVETICA

    override fun textWidth(text: String) = font.getStringWidth(text)

    override fun addPage(widthPt: Float, heightPt: Float, jpeg: ByteArray, runs: List<TextRun>) {
        val page = PDPage(PDRectangle(widthPt, heightPt))
        doc.addPage(page)
        val image = JPEGFactory.createFromByteArray(doc, jpeg)
        PDPageContentStream(doc, page).use { cs ->
            cs.drawImage(image, 0f, 0f, widthPt, heightPt)
            for (r in runs) {
                cs.beginText()
                cs.setRenderingMode(RenderingMode.NEITHER)
                cs.setFont(font, r.fontSize)
                cs.setHorizontalScaling(r.hScale)
                cs.newLineAtOffset(r.x, r.y)
                cs.showText(r.text)
                cs.endText()
            }
        }
    }

    // AES-256 uses javax.crypto only (checked: no Bouncy Castle class is loaded). The owner password is random and thrown away.
    override fun protect(userPassword: CharArray) {
        val owner = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val policy = StandardProtectionPolicy(owner, String(userPassword), AccessPermission())
        policy.encryptionKeyLength = 256
        doc.protect(policy)
    }

    override fun save(out: OutputStream) = doc.save(out)
    override fun close() = doc.close()
}

/** A saved page as PDF input: rendered and read on demand, so only one page is in memory at a time. ID cards carry their paper. */
fun pdfPageInput(renderer: PageRenderer, ocr: OcrService, docId: String, page: StoredPage, country: String, watermark: WatermarkSpec? = null) = PdfPageInput(
    paperHint = if (page.idCard) paperSizeForRegion(country) else null,
    jpeg = { renderer.exportJpeg(docId, page, watermark) },
    text = { ocr.recognise(docId, page) },
)
