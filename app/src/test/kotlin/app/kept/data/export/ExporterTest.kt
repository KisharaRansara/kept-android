package app.kept.data.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kept.data.db.CaptureSource
import app.kept.data.db.ItemEntity
import app.kept.data.db.ItemState
import app.kept.data.db.ReceiptEntity
import app.kept.data.db.ReceiptStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ExporterTest {
    private val today = LocalDate.of(2026, 11, 29)

    @Test fun `csv cells are quoted and formulas are neutralised`() {
        assertEquals("a,\"b,c\",\"say \"\"hi\"\"\",'=SUM(A1),-5\r\n", Exporter.csvRow(listOf("a", "b,c", "say \"hi\"", "=SUM(A1)", "-5")))
    }

    @Test fun `one row per item with deadline statuses`() {
        val r = ReceiptEntity(merchantName = "Harbor & Home", purchaseDate = today.minusDays(5), totalMinor = 9450, currency = "USD", source = CaptureSource.CAMERA, status = ReceiptStatus.ACTIVE)
        val items = listOf(
            ItemEntity(receiptId = r.id, name = "Dutch oven", totalPriceMinor = 8000, returnBy = today.plusDays(25), warrantyEnds = today.minusDays(1)),
            ItemEntity(receiptId = r.id, name = "Lid", totalPriceMinor = 1450, returnBy = today.plusDays(25), state = ItemState.RETURNED),
        )
        val rows = Exporter.csvRows(ExportReceipt(r, items, emptyList()), today)
        assertEquals(2, rows.size)
        assertEquals(Exporter.HEADER.size, rows[0].size)
        assertEquals(listOf("Dutch oven", "80.00", "94.50", "Open", "Ended"), listOf(rows[0][2], rows[0][4], rows[0][5], rows[0][9], rows[0][11]))
        assertEquals("Returned", rows[1][9])
    }

    // PDF export isn't tested here: Robolectric has no real PdfDocument. Check it on a phone.
}
