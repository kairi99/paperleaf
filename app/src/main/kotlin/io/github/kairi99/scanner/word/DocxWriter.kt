// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.word

import io.github.kairi99.scanner.ocr.OcrWord
import io.github.kairi99.scanner.ocr.PageText
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

enum class DocxStyle(val id: String) { NORMAL("Normal"), TITLE("Title"), H1("Heading1"), H2("Heading2") }
enum class DocxAlign(val value: String) { LEFT("left"), CENTER("center"), RIGHT("right") }

sealed interface DocxBlock {
    data class Paragraph(val text: String, val style: DocxStyle, val sizePt: Int, val align: DocxAlign) : DocxBlock
    /** [relWidth] is the share of the scan page's width (0 to 1). */
    data class Picture(val jpeg: ByteArray, val widthPx: Int, val heightPx: Int, val relWidth: Double) : DocxBlock
}

/** One scan page: its size in mm and what goes on it. */
data class DocxPage(val widthMm: Double, val heightMm: Double, val blocks: List<DocxBlock>, val signatures: List<DocxSignature> = emptyList())

/** A placed signature: a transparent PNG and its box (x0, y0, x1, y1, 0 to 1 of the page). It floats in front of the text at that spot. */
class DocxSignature(val png: ByteArray, val box: List<Double>)

// ---------------------------------------------------------------- joining OCR into blocks

private class Line(val text: String, val box: List<Double>, val conf: Float = 100f) {
    val h get() = box[3] - box[1]
    val charW get() = (box[2] - box[0]) / max(1, text.length)
}

private fun median(v: List<Double>) = v.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }

/** Words become lines: a word joins the current line when its centre is within half a line height of the line's centre. */
private fun linesOf(words: List<OcrWord>): List<Line> {
    val rows = mutableListOf<MutableList<OcrWord>>()
    for (w in words.sortedBy { (it.box[1] + it.box[3]) / 2 }) {
        val row = rows.lastOrNull()
        val top = row?.minOf { it.box[1] }; val bot = row?.maxOf { it.box[3] }
        if (row != null && top != null && bot != null && kotlin.math.abs((top + bot) / 2 - (w.box[1] + w.box[3]) / 2) <= 0.5 * (bot - top)) row += w else rows += mutableListOf(w)
    }
    return rows.map { r ->
        val s = r.sortedBy { it.box[0] }
        Line(s.joinToString(" ") { it.text }, listOf(s.minOf { it.box[0] }, s.minOf { it.box[1] }, s.maxOf { it.box[2] }, s.maxOf { it.box[3] }), s.map { it.conf }.average().toFloat())
    }
}

private fun endsSentence(t: String) = t.trimEnd().lastOrNull() in setOf('.', ':', '?', '!')

/** Lines to paragraphs: see the rules in [blocksFor]. Heading and title areas are always one paragraph. */
private fun paragraphsOf(lines: List<Line>, one: Boolean, medH: Double, medW: Double): List<List<Line>> {
    val out = mutableListOf<MutableList<Line>>()
    for (l in lines) {
        val cur = out.lastOrNull()
        val prev = cur?.last()
        val join = cur != null && prev != null && (one || l.text.first().isLowerCase() ||
            (l.box[1] - prev.box[3] < 1.5 * medH && l.box[0] - cur.first().box[0] <= 2 * medW && !endsSentence(prev.text)))
        if (join) cur!! += l else out += mutableListOf(l)
    }
    return out
}

private fun joinText(ls: List<Line>): String {
    val sb = StringBuilder(ls.first().text)
    for (l in ls.drop(1)) {
        if (sb.endsWith("-") && l.text.first().isLowerCase()) sb.setLength(sb.length - 1) else sb.append(' ')
        sb.append(l.text)
    }
    return sb.toString()
}

private fun alignOf(ls: List<Line>, area: List<Double>): DocxAlign {
    val w = area[2] - area[0]
    if (w <= 0) return DocxAlign.LEFT
    val left = ls.map { it.box[0] - area[0] }; val right = ls.map { area[2] - it.box[2] }
    val free = 0.05 * w
    if (ls.indices.all { kotlin.math.abs(left[it] - right[it]) <= free } && left.average() > free) return DocxAlign.CENTER
    if (right.all { it <= 0.03 * w } && left.max() > free) return DocxAlign.RIGHT
    return DocxAlign.LEFT
}

/**
 * The page's blocks in reading order ([areas] are already ordered). TEXT, TITLE and HEADING areas chosen as text become
 * paragraphs from their OCR words (grouped into lines); everything else becomes a [DocxBlock.Picture] from [cropPicture]
 * with `relWidth` set to the box width. Lines join into a paragraph when the next one starts lower-case, or when the gap
 * is under 1.5 line heights, the indent is within 2 character widths of the first line and the previous line doesn't end
 * with . : ? !; a trailing "-" before a lower-case start is dropped. Sizes: title 20 pt, heading 16 pt (line height at least
 * 1.4 times the page's body median) or 13 pt, body 11 pt, 10 or 12 pt when the lines are under 0.85 or over 1.15 times the
 * median. Alignment from the lines' margins inside the area. In a TEXT area, a run of lines whose mean word confidence is
 * under [LINE_PICTURE_LIMIT] becomes one picture (padded by 25% of the run's median line height, clamped to the area). [text] is unused: the areas already own their words.
 */
@Suppress("UNUSED_PARAMETER")
fun blocksFor(areas: PageAreas, text: PageText, pageWmm: Double, cropPicture: (List<Double>) -> DocxBlock.Picture): List<DocxBlock> {
    val per = areas.areas.map { if (it.asText) linesOf(it.words) else emptyList() }
    fun unsure(a: WordArea, l: Line) = a.kind == AreaKind.TEXT && l.conf < LINE_PICTURE_LIMIT
    val body = areas.areas.indices.filter { areas.areas[it].kind == AreaKind.TEXT }.flatMap { i -> per[i].filter { !unsure(areas.areas[i], it) } }
        .ifEmpty { per.flatten() }
    val medH = median(body.map { it.h })
    val medW = median(body.map { it.charW })
    return areas.areas.flatMapIndexed { i, a ->
        if (!a.asText) return@flatMapIndexed listOf(cropPicture(a.box).copy(relWidth = (a.box[2] - a.box[0]).coerceIn(0.0, 1.0)))
        // consecutive lines with the same verdict form one run, in reading order
        val runs = mutableListOf<MutableList<Line>>()
        for (l in per[i]) { val r = runs.lastOrNull(); if (r != null && unsure(a, r[0]) == unsure(a, l)) r += l else runs += mutableListOf(l) }
        runs.flatMap { run ->
            if (unsure(a, run[0])) {
                val pad = 0.25 * median(run.map { it.h })
                val box = listOf(
                    max(a.box[0], run.minOf { it.box[0] } - pad), max(a.box[1], run.minOf { it.box[1] } - pad),
                    min(a.box[2], run.maxOf { it.box[2] } + pad), min(a.box[3], run.maxOf { it.box[3] } + pad),
                )
                return@flatMap listOf(cropPicture(box).copy(relWidth = (box[2] - box[0]).coerceIn(0.0, 1.0)))
            }
            paragraphsOf(run, a.kind != AreaKind.TEXT, medH, medW).map { p ->
                val h = median(p.map { it.h })
                val (style, size) = when {
                    a.kind == AreaKind.TITLE -> DocxStyle.TITLE to 20
                    a.kind == AreaKind.HEADING -> if (h >= 1.4 * medH) DocxStyle.H1 to 16 else DocxStyle.H2 to 13
                    h < 0.85 * medH -> DocxStyle.NORMAL to 10
                    h > 1.15 * medH -> DocxStyle.NORMAL to 12
                    else -> DocxStyle.NORMAL to 11
                }
                DocxBlock.Paragraph(joinText(p), style, size, alignOf(p, a.box))
            }
        }
    }
}

// ---------------------------------------------------------------- the .docx file

/** Escapes for XML and drops what XML 1.0 forbids, including unpaired surrogates. */
internal fun xmlSafe(s: String): String {
    val sb = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> { sb.append(c).append(s[i + 1]); i++ }
            c.isSurrogate() -> {}
            c == '&' -> sb.append("&amp;"); c == '<' -> sb.append("&lt;"); c == '>' -> sb.append("&gt;")
            c == '"' -> sb.append("&quot;"); c == '\'' -> sb.append("&apos;")
            c == '\t' || c == '\n' || c == '\r' || c in ' '..'퟿' || c in ''..'�' -> sb.append(c)
        }
        i++
    }
    return sb.toString()
}

private const val NS = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
    "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
    "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
    "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
    "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\""
private const val HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val MARGIN_MM = 20.0
private fun validSigBox(b: List<Double>) = b.size == 4 && b.all { it.isFinite() && it in 0.0..1.0 } && b[0] < b[2] && b[1] < b[3]
private fun twips(mm: Double) = (mm * 1440 / 25.4).roundToLong()
private fun emu(mm: Double) = (mm * 36000).roundToLong()

/**
 * Writes a Word file with only java.util.zip and hand-built XML. Each scan page starts a new Word page: with a page break
 * when its size equals the previous page's, otherwise with a section break so it can have its own page size and margins.
 * [lang] is the default proofing language (en-US or es-ES).
 */
class DocxWriter(private val lang: String = "en-US") {
    fun write(out: OutputStream, pages: List<DocxPage>, watermarkPng: ByteArray?) {
        val images = mutableListOf<ByteArray>()
        val sigImages = mutableListOf<ByteArray>()
        var drawingId = 1
        fun sect(p: DocxPage) = "<w:sectPr>" + (if (watermarkPng != null) "<w:headerReference w:type=\"default\" r:id=\"rIdHeader\"/>" else "") +
            "<w:pgSz w:w=\"${twips(p.widthMm)}\" w:h=\"${twips(p.heightMm)}\"/>" +
            "<w:pgMar w:top=\"${twips(MARGIN_MM)}\" w:right=\"${twips(MARGIN_MM)}\" w:bottom=\"${twips(MARGIN_MM)}\" w:left=\"${twips(MARGIN_MM)}\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>" +
            "</w:sectPr>"

        fun picture(p: DocxPage, b: DocxBlock.Picture): String {
            val textW = emu(p.widthMm - 2 * MARGIN_MM); val textH = emu(p.heightMm - 2 * MARGIN_MM)
            val aspect = b.heightPx.toDouble() / max(1, b.widthPx)
            var cx = min(textW.toDouble(), b.relWidth * emu(p.widthMm))
            if (cx * aspect > textH) cx = textH / aspect
            val cxl = max(1L, cx.roundToLong()); val cyl = max(1L, (cx * aspect).roundToLong())
            images += b.jpeg
            val n = images.size
            return "<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"$cxl\" cy=\"$cyl\"/>" +
                "<wp:docPr id=\"${drawingId++}\" name=\"Picture $n\"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>" +
                graphic("rIdImg$n", "image$n.jpg", cxl, cyl) + "</wp:inline></w:drawing></w:r>"
        }

        // In front of the text (behindDoc 0), positioned from the margin corner, so it stays where it was placed.
        fun anchors(p: DocxPage): String = p.signatures.filter { validSigBox(it.box) }.joinToString("") { sg ->
            sigImages += sg.png
            val n = sigImages.size
            // Mapped into the content frame like a full-page picture (page shrunk to the text width), so it lands on the scan.
            val k = (p.widthMm - 2 * MARGIN_MM) / p.widthMm
            val x = emu(p.widthMm * k * sg.box[0]); val y = emu(p.heightMm * k * sg.box[1])
            val cx = max(1L, emu(p.widthMm * k * (sg.box[2] - sg.box[0]))); val cy = max(1L, emu(p.heightMm * k * (sg.box[3] - sg.box[1])))
            "<w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\" relativeHeight=\"${1000 + n}\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\">" +
                "<wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"margin\"><wp:posOffset>$x</wp:posOffset></wp:positionH>" +
                "<wp:positionV relativeFrom=\"margin\"><wp:posOffset>$y</wp:posOffset></wp:positionV>" +
                "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/><wp:wrapNone/>" +
                "<wp:docPr id=\"${drawingId++}\" name=\"Signature $n\"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>" +
                graphic("rIdSig$n", "signature$n.png", cx, cy) + "</wp:anchor></w:drawing></w:r>"
        }

        fun paragraph(p: DocxPage, b: DocxBlock, prefix: String): String = when (b) {
            is DocxBlock.Paragraph -> "<w:p><w:pPr><w:pStyle w:val=\"${b.style.id}\"/><w:jc w:val=\"${b.align.value}\"/></w:pPr>$prefix" +
                "<w:r><w:rPr><w:sz w:val=\"${b.sizePt * 2}\"/><w:szCs w:val=\"${b.sizePt * 2}\"/></w:rPr><w:t xml:space=\"preserve\">${xmlSafe(b.text)}</w:t></w:r></w:p>"
            is DocxBlock.Picture -> "<w:p><w:pPr><w:pStyle w:val=\"Normal\"/></w:pPr>$prefix${picture(p, b)}</w:p>"
        }

        val body = StringBuilder()
        pages.forEachIndexed { i, p ->
            val prev = pages.getOrNull(i - 1)
            // the page break rides in the first paragraph, so no empty line starts the new page
            var prefix = if (prev != null && prev.widthMm == p.widthMm && prev.heightMm == p.heightMm) "<w:r><w:br w:type=\"page\"/></w:r>" else ""
            val floating = anchors(p) // on the page's first paragraph, after any page break
            if (p.blocks.isEmpty() && (prefix.isNotEmpty() || floating.isNotEmpty())) body.append("<w:p>$prefix$floating</w:p>")
            else if (p.blocks.isNotEmpty()) prefix += floating
            for (b in p.blocks) { body.append(paragraph(p, b, prefix)); prefix = "" }
            val next = pages.getOrNull(i + 1)
            if (next != null && (next.widthMm != p.widthMm || next.heightMm != p.heightMm)) {
                body.append("<w:p><w:pPr>${sect(p)}</w:pPr></w:p>")
            }
        }
        val last = pages.lastOrNull() ?: DocxPage(210.0, 297.0, emptyList())

        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            fun put(name: String, s: String) = put(name, s.toByteArray(Charsets.UTF_8))
            put("[Content_Types].xml", HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Default Extension=\"jpg\" ContentType=\"image/jpeg\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/><Default Extension=\"png\" ContentType=\"image/png\"/>" +
                "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
                (if (watermarkPng != null) "<Override PartName=\"/word/header1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\"/>" else "") +
                "</Types>")
            put("_rels/.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"$REL/officeDocument\" Target=\"word/document.xml\"/></Relationships>")
            put("word/document.xml", HEAD + "<w:document $NS><w:body>$body${sect(last)}</w:body></w:document>")
            put("word/styles.xml", styles())
            val rels = StringBuilder("<Relationship Id=\"rIdStyles\" Type=\"$REL/styles\" Target=\"styles.xml\"/>")
            if (watermarkPng != null) rels.append("<Relationship Id=\"rIdHeader\" Type=\"$REL/header\" Target=\"header1.xml\"/>")
            images.forEachIndexed { i, _ -> rels.append("<Relationship Id=\"rIdImg${i + 1}\" Type=\"$REL/image\" Target=\"media/image${i + 1}.jpg\"/>") }
            sigImages.forEachIndexed { i, _ -> rels.append("<Relationship Id=\"rIdSig${i + 1}\" Type=\"$REL/image\" Target=\"media/signature${i + 1}.png\"/>") }
            put("word/_rels/document.xml.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">$rels</Relationships>")
            images.forEachIndexed { i, b -> put("word/media/image${i + 1}.jpg", b) }
            sigImages.forEachIndexed { i, b -> put("word/media/signature${i + 1}.png", b) }
            if (watermarkPng != null) {
                put("word/header1.xml", header(last, watermarkPng))
                put("word/_rels/header1.xml.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                    "<Relationship Id=\"rIdWm\" Type=\"$REL/image\" Target=\"media/watermark.png\"/></Relationships>")
                put("word/media/watermark.png", watermarkPng)
            }
        }
    }

    private fun graphic(rid: String, name: String, cx: Long, cy: Long) =
        "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
            "<pic:nvPicPr><pic:cNvPr id=\"0\" name=\"$name\"/><pic:cNvPicPr/></pic:nvPicPr>" +
            "<pic:blipFill><a:blip r:embed=\"$rid\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
            "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
            "</pic:pic></a:graphicData></a:graphic>"

    /** The watermark: one behind-text image centred on the page, in the header so every page repeats it. Sized to the last page. */
    private fun header(p: DocxPage, png: ByteArray): String {
        // PNG header: width and height are big-endian ints at bytes 16 and 20
        fun int(o: Int) = png.slice(o until o + 4).fold(0) { a, b -> (a shl 8) or (b.toInt() and 0xFF) }
        val aspect = if (png.size >= 24) int(20).toDouble() / max(1, int(16)) else 1.0
        var cx = emu(p.widthMm).toDouble()
        if (cx * aspect > emu(p.heightMm)) cx = emu(p.heightMm) / aspect
        val cxl = max(1L, cx.roundToLong()); val cyl = max(1L, (cx * aspect).roundToLong())
        return HEAD + "<w:hdr $NS><w:p><w:pPr><w:pStyle w:val=\"Normal\"/></w:pPr><w:r><w:drawing>" +
            "<wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\" relativeHeight=\"0\" behindDoc=\"1\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\">" +
            "<wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"page\"><wp:align>center</wp:align></wp:positionH>" +
            "<wp:positionV relativeFrom=\"page\"><wp:align>center</wp:align></wp:positionV>" +
            "<wp:extent cx=\"$cxl\" cy=\"$cyl\"/><wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/><wp:wrapNone/>" +
            "<wp:docPr id=\"9000\" name=\"Watermark\"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>" +
            graphic("rIdWm", "watermark.png", cxl, cyl) + "</wp:anchor></w:drawing></w:r></w:p></w:hdr>"
    }

    private fun styles(): String {
        fun style(id: String, name: String, sz: Int?, outline: Int?, default: Boolean = false) =
            "<w:style w:type=\"paragraph\"${if (default) " w:default=\"1\"" else ""} w:styleId=\"$id\"><w:name w:val=\"$name\"/>" +
                (if (default) "" else "<w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/>") + "<w:qFormat/>" +
                "<w:pPr>" + (if (sz != null) "<w:keepNext/>" else "") + (if (outline != null) "<w:outlineLvl w:val=\"$outline\"/>" else "") + "</w:pPr>" +
                (if (sz != null) "<w:rPr><w:b/><w:sz w:val=\"${sz * 2}\"/><w:szCs w:val=\"${sz * 2}\"/></w:rPr>" else "") + "</w:style>"
        return HEAD + "<w:styles $NS><w:docDefaults><w:rPrDefault><w:rPr>" +
            "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/>" +
            "<w:lang w:val=\"$lang\" w:eastAsia=\"$lang\" w:bidi=\"ar-SA\"/></w:rPr></w:rPrDefault>" +
            "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
            style("Normal", "Normal", null, null, default = true) + style("Title", "Title", 20, null) +
            style("Heading1", "heading 1", 16, 0) + style("Heading2", "heading 2", 13, 1) + "</w:styles>"
    }
}
