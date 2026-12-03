// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import io.github.kairi99.scanner.nav.WordAction
import java.text.Normalizer

enum class ExportFormat(val ext: String, val mime: String) {
    PDF("pdf", "application/pdf"),
    WORD("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    IMAGE("jpg", "image/jpeg"),
}

data class ExportRequest(
    val docId: String,
    val name: String,
    val formats: Set<ExportFormat>,
    val searchable: Boolean = true,
    val watermark: WatermarkSpec? = null,
    /** Locks the PDF only. Held in memory for this export; the caller clears it afterwards. */
    val password: CharArray? = null,
)

const val MIN_PASSWORD = 4

/** A password can be set when it has at least [MIN_PASSWORD] characters and the confirmation is the same. */
fun passwordValid(password: CharArray, confirm: CharArray) = password.size >= MIN_PASSWORD && password.contentEquals(confirm)

private const val MAX_NAME = 80
private const val ILLEGAL = "\\/:*?\"<>|"

private fun cleanName(name: String): String {
    val sb = StringBuilder()
    Normalizer.normalize(name.trim(), Normalizer.Form.NFC).codePoints().forEach { cp ->
        val type = Character.getType(cp)
        when {
            cp < 0x20 || cp == 0x7f || (cp < 0x80 && ILLEGAL.indexOf(cp.toChar()) >= 0) -> sb.append('-')
            type == Character.OTHER_SYMBOL.toInt() || type == Character.SURROGATE.toInt() -> Unit
            cp == 0x200D || cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF -> Unit
            else -> sb.appendCodePoint(cp)
        }
    }
    var s = sb.toString().replace(Regex("-{2,}"), "-").replace(Regex(" {2,}"), " ")
        .trimStart('.', ' ').trimEnd('.', ' ')
    if (s.length > MAX_NAME) {
        s = s.take(if (s[MAX_NAME - 1].isHighSurrogate()) MAX_NAME - 1 else MAX_NAME).trimEnd('.', ' ')
    }
    return s
}

fun safeFileName(name: String, ext: String, fallback: String): String {
    val base = cleanName(name).ifEmpty { cleanName(fallback) }.ifEmpty { "Scan" }
    return "$base.$ext"
}

/** The file name without its extension, as [safeFileName] makes it. */
fun baseName(name: String, fallback: String) = safeFileName(name, "x", fallback).removeSuffix(".x")

/** Adds " (2)", " (3)" before the extension of each name that is repeated or already taken, rather than reuse a name. */
fun freeNames(names: List<String>, exists: (String) -> Boolean): List<String> {
    val used = HashSet<String>()
    return names.map { name ->
        val dot = name.lastIndexOf('.')
        val stem = name.substring(0, dot); val ext = name.substring(dot)
        var n = 1
        var candidate = name
        while (candidate in used || exists(candidate)) candidate = "$stem (${++n})$ext"
        used += candidate
        candidate
    }
}

/** "<base>.jpg" for one page, else "<base> 1.jpg"…, never a name that [exists]. */
fun numberedImageNames(base: String, count: Int, exists: (String) -> Boolean): List<String> =
    freeNames(List(count) { i -> if (count == 1) "$base.jpg" else "$base ${i + 1}.jpg" }, exists)

/** The mime type for sharing [files] together: their common one, else any type. */
fun shareMime(files: List<ExportedFile>) = files.map { it.mime }.distinct().singleOrNull() ?: "*/*"

/** The names the sheet says it will make, e.g. "Receipt.pdf · Receipt 1.jpg…". */
fun makesNames(formats: Set<ExportFormat>, base: String, pages: Int) = formats.sorted().joinToString(" · ") {
    if (it == ExportFormat.IMAGE && pages > 1) "$base 1.jpg…" else "$base.${it.ext}"
}

/** What Save to phone or Share does next. */
enum class ExportStep { CHECK_WORD, PICK_FILE, BUILD }

/** Word opens Check Word file first ([wordChecked] false); then Save asks for the file and Share builds at once. */
fun exportStep(formats: Set<ExportFormat>, action: WordAction, wordChecked: Boolean): ExportStep = when {
    ExportFormat.WORD in formats && !wordChecked -> ExportStep.CHECK_WORD
    action == WordAction.SAVE -> ExportStep.PICK_FILE
    else -> ExportStep.BUILD
}

/** In Word the watermark is a picture behind the text, so a large picture can cover it. */
fun showWordWatermarkNote(formats: Set<ExportFormat>, watermark: WatermarkSpec?) = ExportFormat.WORD in formats && watermark != null
