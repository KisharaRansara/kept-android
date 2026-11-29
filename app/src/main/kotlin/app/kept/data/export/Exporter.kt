package app.kept.data.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.kept.core.parser.model.Money
import app.kept.data.db.AttachmentKind
import app.kept.data.db.ItemEntity
import app.kept.data.db.ItemState
import app.kept.data.db.KeptDatabase
import app.kept.data.db.ReceiptEntity
import app.kept.data.db.ReceiptStatus
import app.kept.data.files.AttachmentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One saved receipt with its items and first photo path, ready to export. */
data class ExportReceipt(val receipt: ReceiptEntity, val items: List<ItemEntity>, val photoPaths: List<String>)

/** Spreadsheet (CSV) and printable (PDF) exports of saved receipts. Written only where the user chooses. */
class Exporter(private val db: KeptDatabase, private val files: AttachmentStore) {

    suspend fun load(): List<ExportReceipt> = withContext(Dispatchers.IO) {
        db.receiptDao().idsWithStatus(ReceiptStatus.ACTIVE).mapNotNull { id ->
            val r = db.receiptDao().get(id) ?: return@mapNotNull null
            val photos = db.attachmentDao().forReceipt(id).filter { it.kind == AttachmentKind.PAGE_IMAGE }.map { it.relativePath }
            ExportReceipt(r, db.itemDao().forReceipt(id), photos)
        }.sortedByDescending { it.receipt.purchaseDate }
    }

    suspend fun writeCsv(out: OutputStream, today: LocalDate = LocalDate.now()): Int = withContext(Dispatchers.IO) {
        val data = load()
        out.bufferedWriter().use { w ->
            w.write('﻿'.toString()) // so Excel opens accents and currency symbols correctly
            w.write(csvRow(HEADER))
            data.forEach { e -> csvRows(e, today).forEach { w.write(csvRow(it)) } }
        }
        data.size
    }

    suspend fun writePdf(out: OutputStream, today: LocalDate = LocalDate.now()): Int = withContext(Dispatchers.IO) {
        val data = load()
        val doc = PdfDocument()
        try {
            var pageNo = 1
            // Cover and summary table, as many pages as it takes.
            val rows = data.map { e ->
                listOf(
                    e.receipt.purchaseDate?.format(DATE).orEmpty(),
                    e.receipt.merchantName.orEmpty(),
                    money(e.receipt.totalMinor, e.receipt.currency),
                    returnStatus(e.items.firstOrNull(), today),
                    warrantyStatus(e.items.firstOrNull(), today),
                )
            }
            var start = 0
            do {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo++).create())
                val c = page.canvas
                var y = M.toFloat()
                if (start == 0) {
                    c.drawText("Kept receipts", M.toFloat(), y + 22, paint(22f, bold = true))
                    y += 40
                    c.drawText("Exported ${today.format(DATE)} · ${data.size} receipt${if (data.size == 1) "" else "s"}", M.toFloat(), y, paint(11f, color = MUTED))
                    y += 30
                }
                val cols = floatArrayOf(0f, 80f, 250f, 330f, 430f)
                listOf("Date", "Store", "Total", "Return", "Warranty").forEachIndexed { i, h -> c.drawText(h, M + cols[i], y, paint(9.5f, bold = true, color = MUTED)) }
                y += 8
                c.drawLine(M.toFloat(), y, (W - M).toFloat(), y, line())
                y += 16
                while (start < rows.size && y < H - M) {
                    rows[start].forEachIndexed { i, v -> c.drawText(ellipsize(v, if (i == 4) 115f else cols.getOrElse(i + 1) { 500f } - cols[i] - 8, paint(9.5f)), M + cols[i], y, paint(9.5f)) }
                    y += 18
                    start++
                }
                doc.finishPage(page)
            } while (start < rows.size)

            // One page per receipt: details, then its first photo.
            data.forEach { e ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo++).create())
                val c = page.canvas
                var y = M.toFloat()
                val r = e.receipt
                c.drawText(r.merchantName ?: "Receipt", M.toFloat(), y + 18, paint(18f, bold = true))
                y += 38
                val facts = listOfNotNull(
                    r.purchaseDate?.let { "Bought: ${it.format(DATE)}" },
                    r.totalMinor?.let { "Total: ${money(it, r.currency)}" },
                    r.paymentLabel?.let { "Paid with: $it" },
                    r.orderNumber?.let { "Order number: $it" },
                    "Return: ${returnStatus(e.items.firstOrNull(), today)}",
                    "Warranty: ${warrantyStatus(e.items.firstOrNull(), today)}",
                    e.items.mapNotNull { it.serialNumber }.firstOrNull()?.let { "Serial number: $it" },
                )
                facts.forEach { c.drawText(it, M.toFloat(), y, paint(10.5f)); y += 16 }
                if (e.items.isNotEmpty()) {
                    y += 6
                    val itemsText = e.items.joinToString("\n") { (if (it.quantity > 1) "${it.quantity} × " else "") + it.name + (it.totalPriceMinor?.let { p -> "  ·  " + money(p, r.currency) } ?: "") }
                    y = drawWrapped(c, itemsText, y, paint(10f, color = MUTED))
                }
                e.photoPaths.firstOrNull()?.let { path -> decode(files.resolve(path).path, 1200) }?.let { bmp ->
                    y += 14
                    val box = RectF(M.toFloat(), y, (W - M).toFloat(), (H - M).toFloat())
                    val scale = minOf(box.width() / bmp.width, box.height() / bmp.height)
                    val w = bmp.width * scale
                    val h = bmp.height * scale
                    c.drawBitmap(bmp, null, RectF(box.left, box.top, box.left + w, box.top + h), Paint(Paint.FILTER_BITMAP_FLAG))
                    bmp.recycle()
                }
                doc.finishPage(page)
            }
            doc.writeTo(out)
        } finally {
            doc.close()
            out.close()
        }
        data.size
    }

    private fun drawWrapped(c: Canvas, text: String, y: Float, p: TextPaint): Float {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, p, W - 2 * M).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        c.save()
        c.translate(M.toFloat(), y - p.textSize)
        layout.draw(c)
        c.restore()
        return y + layout.height
    }

    companion object {
        private const val W = 595 // A4, points
        private const val H = 842
        private const val M = 40
        private val MUTED = Color.rgb(93, 98, 106)
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

        val HEADER = listOf(
            "Store", "Purchase date", "Item", "Quantity", "Item price", "Receipt total", "Currency", "Category",
            "Return by", "Return status", "Warranty until", "Warranty status", "Serial number", "Paid with", "Order number",
        )

        /** One CSV row per item (a receipt with no items gets one row). */
        fun csvRows(e: ExportReceipt, today: LocalDate): List<List<String>> {
            val r = e.receipt
            val items = e.items.ifEmpty { listOf(null) }
            return items.map { i ->
                listOf(
                    r.merchantName.orEmpty(),
                    r.purchaseDate?.toString().orEmpty(),
                    i?.name.orEmpty(),
                    i?.quantity?.toString().orEmpty(),
                    i?.totalPriceMinor?.let { Money(it, r.currency ?: "USD").toDecimal().toPlainString() }.orEmpty(),
                    r.totalMinor?.let { Money(it, r.currency ?: "USD").toDecimal().toPlainString() }.orEmpty(),
                    r.currency.orEmpty(),
                    (i?.category ?: r.category)?.name?.lowercase()?.replaceFirstChar { it.titlecase() }.orEmpty(),
                    i?.returnBy?.toString().orEmpty(),
                    returnStatus(i, today),
                    i?.warrantyEnds?.toString().orEmpty(),
                    warrantyStatus(i, today),
                    i?.serialNumber.orEmpty(),
                    r.paymentLabel.orEmpty(),
                    r.orderNumber.orEmpty(),
                )
            }
        }

        /** RFC 4180: quote when needed, double the quotes. Cells starting with = + - @ are prefixed so spreadsheets don't run them. */
        fun csvRow(cells: List<String>): String = cells.joinToString(",") { raw ->
            val v = if (raw.isNotEmpty() && raw[0] in "=+-@" && raw.toDoubleOrNull() == null) "'$raw" else raw
            if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
        } + "\r\n"

        fun returnStatus(i: ItemEntity?, today: LocalDate): String = when {
            i == null -> ""
            i.state == ItemState.RETURNED -> "Returned"
            i.noReturns -> "No returns"
            i.returnResolved -> "Kept"
            i.returnBy == null -> "Not set"
            i.returnBy.isBefore(today) -> "Closed"
            else -> "Open"
        }

        fun warrantyStatus(i: ItemEntity?, today: LocalDate): String = when {
            i == null -> ""
            i.lifetimeWarranty -> "Lifetime"
            i.warrantyEnds == null -> "None"
            i.warrantyEnds.isBefore(today) -> "Ended"
            else -> "Covered"
        }

        private fun money(minor: Long?, currency: String?): String =
            minor?.let { Money(it, currency ?: "USD").toDecimal().toPlainString() + " " + (currency ?: "") }.orEmpty()

        private fun paint(size: Float, bold: Boolean = false, color: Int = Color.rgb(22, 24, 28)) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

        private fun line() = Paint().apply { color = Color.rgb(220, 220, 215); strokeWidth = 0.8f }

        private fun ellipsize(text: String, width: Float, p: Paint): String {
            if (p.measureText(text) <= width) return text
            var t = text
            while (t.isNotEmpty() && p.measureText("$t…") > width) t = t.dropLast(1)
            return "$t…"
        }

        private fun decode(path: String, maxWidth: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxWidth) sample *= 2
            return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}
