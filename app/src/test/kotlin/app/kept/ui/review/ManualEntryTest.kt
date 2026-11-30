package app.kept.ui.review

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kept.KeptApplication
import app.kept.data.ReviewedItem
import app.kept.data.ReviewedReceipt
import app.kept.data.db.CaptureSource
import app.kept.data.db.ReceiptStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Adding a receipt by hand: the review form starts empty and nothing is stored until Save. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ManualEntryTest {
    private val app get() = ApplicationProvider.getApplicationContext<KeptApplication>()
    private val db get() = app.container.database

    private fun saved(status: ReceiptStatus = ReceiptStatus.ACTIVE) = runBlocking { db.receiptDao().idsWithStatus(status) }

    @Test fun `a new form starts today, ready to fill in, and stores nothing`() {
        val vm = ReviewViewModel(app.container, null)
        val s = vm.state.value
        assertTrue(s.isNew)
        assertFalse(s.reading)
        assertEquals(LocalDate.now(), s.form.purchaseDate)
        assertFalse("needs a store first", s.canSave)
        vm.onMerchant("Lumen")
        assertTrue(vm.state.value.canSave)
        // Walking away: no draft left behind on Home.
        assertTrue(saved().isEmpty())
        assertTrue(saved(ReceiptStatus.NEEDS_REVIEW).isEmpty())
        assertTrue(saved(ReceiptStatus.DRAFT).isEmpty())
    }

    @Test fun `saving creates an active receipt with the item, total and reminders`() {
        val vm = ReviewViewModel(app.container, null)
        vm.onMerchant("Lumen")
        vm.onItemName("Desk lamp")
        vm.onTotal("45.90")
        vm.onCurrency("USD")
        vm.onReturnDays(30)
        vm.onWarrantyMonths(12)
        vm.save {}
        // save() runs on the main thread with Room's own threads in between.
        repeat(250) {
            if (saved().isNotEmpty()) return@repeat
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        val id = saved().single()
        runBlocking {
            val r = db.receiptDao().get(id)!!
            assertEquals(CaptureSource.MANUAL, r.source)
            assertEquals("Lumen", r.merchantName)
            assertEquals(4590L, r.totalMinor)
            val item = db.itemDao().forReceipt(id).single()
            assertEquals("Desk lamp", item.name)
            assertEquals(4590L, item.totalPriceMinor)
            assertEquals(LocalDate.now().plusDays(30), item.returnBy)
            assertEquals(LocalDate.now().plusMonths(12), item.warrantyEnds)
            assertTrue("return and warranty reminders", db.reminderDao().forReceipt(id).size >= 4)
            assertTrue("no photos", db.attachmentDao().forReceipt(id).isEmpty())
        }
    }

    @Test fun `editing a hand-typed receipt opens straight away, without waiting for a scan`() {
        val id = runBlocking {
            app.container.repository.createManual(
                ReviewedReceipt("Lumen", LocalDate.now(), 4590, "USD", null, LocalDate.now().plusDays(30), "Set by you", false,
                    null, null, false, listOf(ReviewedItem("Desk lamp", 1, 4590, null)), null, null, null, null),
            ).first
        }
        val vm = ReviewViewModel(app.container, id)
        repeat(250) {
            if (!vm.state.value.reading) return@repeat
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        val s = vm.state.value
        assertFalse(s.reading)
        assertTrue(s.editing)
        assertEquals("Desk lamp", s.form.itemName)
    }
}
