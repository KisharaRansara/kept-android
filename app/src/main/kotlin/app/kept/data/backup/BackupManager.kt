package app.kept.data.backup

import android.content.Context
import app.kept.BuildConfig
import app.kept.data.db.KeptDatabase
import app.kept.data.db.ReceiptStatus
import app.kept.data.files.AttachmentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Encrypted backups (.keptbackup): the database and every receipt photo, in one password-protected file
 * that the user keeps wherever they like. Nothing is uploaded anywhere by Kept.
 */
class BackupManager(
    private val context: Context,
    private val database: () -> KeptDatabase,
) {
    data class Summary(val receipts: Int, val createdAt: String?, val appVersion: String?)

    private val dbFile get() = context.getDatabasePath(KeptDatabase.NAME)
    private val receiptsDir get() = File(context.filesDir, AttachmentStore.ROOT)
    private val staging get() = File(context.filesDir, "restore-staging")

    /** Writes a backup to [out] (closes it). Returns how many receipts it holds. */
    suspend fun export(out: OutputStream, password: CharArray): Int = withContext(Dispatchers.IO) {
        val db = database()
        val count = db.receiptDao().idsWithStatus(ReceiptStatus.ACTIVE).size
        // Fold the write-ahead log into the main file so one file holds everything.
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        ZipOutputStream(BackupCrypto.encrypting(out, password)).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(
                JSONObject()
                    .put("format", FORMAT)
                    .put("dbVersion", db.openHelper.readableDatabase.version)
                    .put("appVersion", BuildConfig.VERSION_NAME)
                    .put("createdAt", Instant.now().toString())
                    .put("receipts", count)
                    .toString().toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(DB_ENTRY))
            dbFile.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            receiptsDir.walkTopDown().filter { it.isFile }.forEach { f ->
                zip.putNextEntry(ZipEntry(FILES_PREFIX + f.relativeTo(receiptsDir).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        count
    }

    /**
     * Step 1 of a restore: decrypts and checks the backup into a staging folder, without touching the
     * current data. Throws with a readable message if the password is wrong or the file is damaged.
     */
    suspend fun stage(input: InputStream, password: CharArray): Summary = withContext(Dispatchers.IO) {
        staging.deleteRecursively()
        staging.mkdirs()
        var manifest: JSONObject? = null
        var sawDb = false
        try {
            ZipInputStream(BackupCrypto.decrypting(input, password)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    when {
                        name == MANIFEST -> manifest = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                        name == DB_ENTRY -> { File(staging, "kept.db").outputStream().use { zip.copyTo(it) }; sawDb = true }
                        name.startsWith(FILES_PREFIX) && !entry.isDirectory -> {
                            val target = File(staging, name).canonicalFile
                            // Never write outside the staging folder, whatever the file says.
                            if (!target.path.startsWith(staging.canonicalPath + File.separator)) throw IOException("The backup file is damaged.")
                            target.parentFile?.mkdirs()
                            target.outputStream().use { zip.copyTo(it) }
                        }
                    }
                }
            }
            val m = manifest ?: throw BackupCrypto.NotABackupException()
            if (!sawDb) throw IOException("The backup file is damaged.")
            if (m.optInt("format") > FORMAT || m.optInt("dbVersion") > currentDbVersion()) {
                throw IOException("This backup was made by a newer version of Kept. Update Kept, then try again.")
            }
            Summary(m.optInt("receipts"), m.optString("createdAt").ifEmpty { null }, m.optString("appVersion").ifEmpty { null })
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
    }

    /**
     * Step 2: swaps the staged backup in. The database must be closed first; the caller restarts the app
     * afterwards so everything (and every reminder) loads fresh from the restored data.
     */
    suspend fun applyStaged() = withContext(Dispatchers.IO) {
        val stagedDb = File(staging, "kept.db")
        val stagedFiles = File(staging, FILES_PREFIX.trimEnd('/'))
        check(stagedDb.exists()) { "Nothing to restore" }
        // Everything is already on this phone's storage, so each step is a rename: instant, and it
        // either happens or it doesn't. Old data is only deleted once the new data is in place.
        database().close()
        dbFile.parentFile?.mkdirs()
        listOf("-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
        if (!stagedDb.renameTo(dbFile)) stagedDb.copyTo(dbFile, overwrite = true)
        val old = File(context.filesDir, "receipts-old")
        old.deleteRecursively()
        if (receiptsDir.exists() && !receiptsDir.renameTo(old)) {
            old.deleteRecursively()
            receiptsDir.deleteRecursively()
        }
        if (stagedFiles.exists() && !stagedFiles.renameTo(receiptsDir)) stagedFiles.copyRecursively(receiptsDir, overwrite = true)
        old.deleteRecursively()
        staging.deleteRecursively()
    }

    fun discardStaged() = staging.deleteRecursively()

    private fun currentDbVersion(): Int = database().openHelper.readableDatabase.version

    companion object {
        /** 2 (0.2.4): receipts can be typed in by hand. Older versions can't read those, so they ask to update. */
        const val FORMAT = 2
        const val EXTENSION = "keptbackup"
        private const val MANIFEST = "manifest.json"
        private const val DB_ENTRY = "database/kept.db"
        private const val FILES_PREFIX = "receipts/"
    }
}
