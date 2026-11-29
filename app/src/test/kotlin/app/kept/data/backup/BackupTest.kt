package app.kept.data.backup

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kept.KeptApplication
import app.kept.data.ReviewedItem
import app.kept.data.ReviewedReceipt
import app.kept.data.db.AttachmentEntity
import app.kept.data.db.AttachmentKind
import app.kept.data.db.CaptureSource
import app.kept.data.db.KeptDatabase
import app.kept.data.db.ReceiptEntity
import app.kept.data.db.ReceiptStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackupTest {
    private val app get() = ApplicationProvider.getApplicationContext<KeptApplication>()
    private val c get() = app.container
    private val photo = Random(1).nextBytes(300_000)

    private fun seed(): String = runBlocking {
        val r = ReceiptEntity(source = CaptureSource.CAMERA, status = ReceiptStatus.NEEDS_REVIEW)
        c.database.receiptDao().insert(r)
        val rel = "receipts/${r.id}/page-0.jpg"
        File(app.filesDir, rel).apply { parentFile!!.mkdirs(); writeBytes(photo) }
        c.database.attachmentDao().insertAll(listOf(AttachmentEntity(receiptId = r.id, kind = AttachmentKind.PAGE_IMAGE, relativePath = rel, pageIndex = 0, sha256 = "x")))
        c.repository.saveReviewed(
            r.id,
            ReviewedReceipt("Northline", LocalDate.now().minusDays(2), 34900, "USD", null, LocalDate.now().plusDays(20), "Printed on the receipt", false,
                LocalDate.now().plusDays(300), null, false, listOf(ReviewedItem("Headphones", 1, 34900, null)), "SN-1", null, null, null),
            LocalDateTime.now(),
        )
        r.id
    }

    private fun backupBytes(password: String): ByteArray = runBlocking {
        val out = ByteArrayOutputStream()
        assertEquals(1, c.backup.export(out, password.toCharArray()))
        out.toByteArray()
    }

    @Test fun `backup, delete everything, restore brings the receipt and its photo back`() = runBlocking {
        val id = seed()
        val bytes = backupBytes("correct horse")
        c.repository.deleteEverything()
        assertTrue(c.database.receiptDao().idsWithStatus(ReceiptStatus.ACTIVE).isEmpty())
        assertTrue(!File(app.filesDir, "receipts/$id/page-0.jpg").exists())

        val summary = c.backup.stage(ByteArrayInputStream(bytes), "correct horse".toCharArray())
        assertEquals(1, summary.receipts)
        c.backup.applyStaged()

        // The app restarts after a restore; here, open the restored database fresh.
        val db = Room.databaseBuilder(app, KeptDatabase::class.java, KeptDatabase.NAME).build()
        try {
            val r = db.receiptDao().get(id)!!
            assertEquals("Northline", r.merchantName)
            assertEquals("SN-1", db.itemDao().forReceipt(id).single().serialNumber)
            assertEquals(5, db.reminderDao().forReceipt(id).size)
        } finally {
            db.close()
        }
        assertArrayEquals(photo, File(app.filesDir, "receipts/$id/page-0.jpg").readBytes())
    }

    @Test fun `wrong password, damaged file and a non-backup are all refused without touching data`() = runBlocking {
        seed()
        val bytes = backupBytes("correct horse")
        try { c.backup.stage(ByteArrayInputStream(bytes), "wrong password".toCharArray()); fail() } catch (e: BackupCrypto.WrongPasswordException) {}
        val damaged = bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x40).toByte() }
        try { c.backup.stage(ByteArrayInputStream(damaged), "correct horse".toCharArray()); fail() } catch (e: IOException) {}
        try { c.backup.stage(ByteArrayInputStream("hello".toByteArray()), "x".toCharArray()); fail() } catch (e: BackupCrypto.NotABackupException) {}
        assertEquals(1, c.database.receiptDao().idsWithStatus(ReceiptStatus.ACTIVE).size)
    }

    @Test fun `encryption round-trips large data and refuses a cut-off file`() {
        val data = Random(7).nextBytes(3_500_000) // several 1 MiB chunks
        val out = ByteArrayOutputStream()
        BackupCrypto.encrypting(out, "pw-12345678".toCharArray(), iterations = 20_000).use { it.write(data) }
        val sealed = out.toByteArray()
        val back = BackupCrypto.decrypting(ByteArrayInputStream(sealed), "pw-12345678".toCharArray()).readBytes()
        assertArrayEquals(data, back)
        // Drop the final chunk: must not silently return a shorter backup.
        val cut = sealed.copyOf(sealed.size - 200_000)
        try { BackupCrypto.decrypting(ByteArrayInputStream(cut), "pw-12345678".toCharArray()).readBytes(); fail() } catch (e: IOException) {}
    }
}
