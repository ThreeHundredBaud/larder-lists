package ca.phantomnomad.larderlists.domain

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import ca.phantomnomad.larderlists.data.Recipe
import java.io.File

/** Turns a recipe into text or a PDF recipe card, and sends it with Android's share sheet. */
object RecipeShare {

    /** "Serves 4 · Prep 15 min · Cook 1 hr", leaving out what's blank. */
    fun summary(r: Recipe): String = listOfNotNull(
        r.servings.takeIf { it.isNotBlank() }?.let { if (it.first().isDigit()) "Serves $it" else it },
        r.prepTime.takeIf { it.isNotBlank() }?.let { "Prep $it" },
        r.cookTime.takeIf { it.isNotBlank() }?.let { "Cook $it" },
    ).joinToString(" · ")

    /** "2 cups flour (sifted)". */
    fun ingredientLine(quantity: String, name: String, note: String): String =
        listOf(quantity, name).filter { it.isNotBlank() }.joinToString(" ") +
            if (note.isNotBlank()) " ($note)" else ""

    /** The recipe as plain text, for an email, a message or a note. */
    fun text(r: Recipe): String = buildString {
        appendLine(listOf(r.icon, r.title).filter { it.isNotBlank() }.joinToString(" "))
        summary(r).takeIf { it.isNotBlank() }?.let { appendLine(it) }
        if (r.ingredients.isNotEmpty()) {
            appendLine()
            appendLine("INGREDIENTS")
            r.ingredients.forEach { appendLine("• " + ingredientLine(it.quantity, it.name, it.note)) }
        }
        if (r.steps.isNotEmpty()) {
            appendLine()
            appendLine("METHOD")
            r.steps.forEachIndexed { i, step -> appendLine("${i + 1}. $step") }
        }
        if (r.notes.isNotBlank()) {
            appendLine()
            appendLine("NOTES")
            appendLine(r.notes.trim())
        }
        if (r.source.isNotBlank()) {
            appendLine()
            appendLine("From: ${r.source.trim()}")
        }
        appendLine()
        append("Sent from Larder Lists")
    }.trim()

    /** Opens the share sheet with the recipe as text. */
    fun sendText(context: Context, r: Recipe) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Recipe: ${r.title}")
            .putExtra(Intent.EXTRA_TEXT, text(r))
        runCatching { context.startActivity(Intent.createChooser(send, "Send ${r.title}")) }
    }

    /**
     * Opens the share sheet with the recipe as a PDF recipe card (with its photo, if [photo] is
     * given), and the text in the message too. Blocks while the PDF is made: call off the main thread,
     * then [startShare] on it.
     */
    fun makePdf(context: Context, r: Recipe, photo: File?): File {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only the latest one is ever needed
        val safeName = r.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifBlank { "Recipe" }.take(60)
        val file = File(dir, "$safeName.pdf")
        PdfCard(r, photo).writeTo(file)
        return file
    }

    fun startShare(context: Context, r: Recipe, pdf: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", pdf)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Recipe: ${r.title}")
            .putExtra(Intent.EXTRA_TEXT, "Here's the recipe for ${r.title}.\n\nSent from Larder Lists")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(pdf.name, uri)
        runCatching {
            context.startActivity(Intent.createChooser(send, "Send ${r.title}").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    /** Lays the recipe out on US Letter pages (they print fine on A4 too). */
    private class PdfCard(private val r: Recipe, private val photo: File?) {
        private val pageWidth = 612
        private val pageHeight = 792
        private val margin = 54
        private val contentWidth = pageWidth - 2 * margin

        private val green = Color.rgb(0x2E, 0x6B, 0x3F)
        private val titlePaint = textPaint(24f, bold = true, color = green)
        private val subPaint = textPaint(11f, color = Color.DKGRAY)
        private val headPaint = textPaint(13f, bold = true, color = green)
        private val bodyPaint = textPaint(11f)
        private val footPaint = textPaint(8f, color = Color.GRAY)

        private val doc = PdfDocument()
        private var page: PdfDocument.Page? = null
        private var pageNumber = 0
        private var y = 0f

        fun writeTo(file: File) {
            newPage()
            block(listOf(r.icon, r.title).filter { it.isNotBlank() }.joinToString(" "), titlePaint, after = 4f)
            summary(r).takeIf { it.isNotBlank() }?.let { block(it, subPaint, after = 2f) }
            r.tagList.takeIf { it.isNotEmpty() }?.let { block(it.joinToString(" · "), subPaint, after = 2f) }
            y += 10f
            drawPhoto()
            if (r.ingredients.isNotEmpty()) {
                heading("Ingredients")
                r.ingredients.forEach { block("•  " + ingredientLine(it.quantity, it.name, it.note), bodyPaint, indent = 8, after = 3f) }
            }
            if (r.steps.isNotEmpty()) {
                heading("Method")
                r.steps.forEachIndexed { i, step -> block("${i + 1}.  $step", bodyPaint, indent = 8, after = 6f) }
            }
            if (r.notes.isNotBlank()) {
                heading("Notes")
                block(r.notes.trim(), bodyPaint, after = 4f)
            }
            if (r.source.isNotBlank()) {
                y += 6f
                block("From: ${r.source.trim()}", subPaint)
            }
            finishPage()
            file.outputStream().use { doc.writeTo(it) }
            doc.close()
        }

        private fun heading(text: String) {
            y += 12f
            // Keep a heading with at least a couple of lines after it.
            if (y + 60f > pageHeight - margin) {
                finishPage()
                newPage()
            }
            block(text, headPaint, after = 6f)
        }

        /** Draws wrapped text, carrying on onto a new page line by line when it runs off the end. */
        private fun block(text: String, paint: TextPaint, indent: Int = 0, after: Float = 0f) {
            val width = contentWidth - indent
            val layout = staticLayout(text, paint, width)
            var line = 0
            while (line < layout.lineCount) {
                val room = pageHeight - margin - y
                // How many more lines fit on this page.
                var last = line
                while (last < layout.lineCount && layout.getLineBottom(last) - layout.getLineTop(line) <= room) last++
                if (last == line) {
                    finishPage()
                    newPage()
                    continue
                }
                val canvas = page!!.canvas
                val top = layout.getLineTop(line).toFloat()
                val bottom = layout.getLineBottom(last - 1).toFloat()
                canvas.save()
                canvas.translate((margin + indent).toFloat(), y - top)
                canvas.clipRect(0f, top, width.toFloat(), bottom)
                layout.draw(canvas)
                canvas.restore()
                y += bottom - top
                line = last
            }
            y += after
        }

        private fun drawPhoto() {
            val file = photo?.takeIf { it.exists() } ?: return
            val bitmap = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() ?: return
            val maxHeight = 260f
            val scale = minOf(contentWidth.toFloat() / bitmap.width, maxHeight / bitmap.height)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            if (y + h > pageHeight - margin) {
                finishPage()
                newPage()
            }
            val left = margin + (contentWidth - w) / 2
            page!!.canvas.drawBitmap(
                bitmap, null,
                Rect(left.toInt(), y.toInt(), (left + w).toInt(), (y + h).toInt()),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
            bitmap.recycle()
            y += h + 8f
        }

        private fun newPage() {
            pageNumber++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            y = margin.toFloat()
        }

        private fun finishPage() {
            val p = page ?: return
            val footer = "From Larder Lists" + if (pageNumber > 1) "  ·  page $pageNumber" else ""
            p.canvas.drawText(footer, margin.toFloat(), (pageHeight - margin / 2).toFloat(), footPaint)
            doc.finishPage(p)
            page = null
        }

        private fun textPaint(size: Float, bold: Boolean = false, color: Int = Color.BLACK) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }

        private fun staticLayout(text: String, paint: TextPaint, width: Int): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.15f)
                .build()
    }
}
