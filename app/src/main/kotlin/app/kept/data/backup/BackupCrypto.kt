package app.kept.data.backup

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The .keptbackup container: a password-encrypted stream.
 *
 * Layout: "KEPTBAK" + version byte, PBKDF2 iteration count (int), 16-byte salt, 8-byte nonce prefix,
 * then chunks of [length int][AES-256-GCM ciphertext + tag]. Each chunk's 12-byte nonce is the prefix
 * plus its index, and its additional data says whether it's the last one, so chunks can't be dropped,
 * reordered or cut off without the decryption failing. Chunks keep memory low on big backups.
 */
object BackupCrypto {
    private val MAGIC = "KEPTBAK".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    const val ITERATIONS = 210_000
    private const val CHUNK = 1 shl 20 // 1 MiB of plaintext per chunk
    private const val TAG_BITS = 128

    class WrongPasswordException : IOException("Wrong password, or the file isn't a Kept backup.")
    class NotABackupException : IOException("This file isn't a Kept backup.")

    fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** Wraps [out]: everything written to the result is encrypted. Close it to write the final chunk. */
    fun encrypting(out: OutputStream, password: CharArray, iterations: Int = ITERATIONS): OutputStream {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val prefix = ByteArray(8).also(random::nextBytes)
        val key = deriveKey(password, salt, iterations)
        val data = DataOutputStream(out)
        data.write(MAGIC)
        data.writeByte(VERSION.toInt())
        data.writeInt(iterations)
        data.write(salt)
        data.write(prefix)
        return object : OutputStream() {
            private val buffer = ByteArrayOutputStream(CHUNK)
            private var index = 0
            private var closed = false

            override fun write(b: Int) {
                buffer.write(b)
                if (buffer.size() >= CHUNK) flushChunk(last = false)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off
                var remaining = len
                while (remaining > 0) {
                    val n = minOf(remaining, CHUNK - buffer.size())
                    buffer.write(b, o, n)
                    o += n
                    remaining -= n
                    if (buffer.size() >= CHUNK) flushChunk(last = false)
                }
            }

            private fun flushChunk(last: Boolean) {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce(prefix, index)))
                cipher.updateAAD(aad(index, last))
                val sealed = cipher.doFinal(buffer.toByteArray())
                data.writeInt(sealed.size)
                data.write(sealed)
                buffer.reset()
                index++
            }

            override fun close() {
                if (closed) return
                closed = true
                flushChunk(last = true)
                data.flush()
                out.close()
            }
        }
    }

    /** Wraps [input]: reading the result gives the decrypted data, or throws if anything doesn't check out. */
    fun decrypting(input: InputStream, password: CharArray): InputStream {
        val data = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        try {
            data.readFully(magic)
        } catch (e: EOFException) {
            throw NotABackupException()
        }
        if (!magic.contentEquals(MAGIC)) throw NotABackupException()
        if (data.readByte() != VERSION) throw IOException("This backup was made by a newer version of Kept. Update Kept, then try again.")
        val iterations = data.readInt()
        if (iterations !in 10_000..10_000_000) throw NotABackupException()
        val salt = ByteArray(16).also(data::readFully)
        val prefix = ByteArray(8).also(data::readFully)
        val key = deriveKey(password, salt, iterations)

        return object : InputStream() {
            private var current = ByteArray(0)
            private var pos = 0
            private var index = 0
            private var finished = false

            /** Reads and checks the next chunk. Only the last one may end the stream. */
            private fun next(): Boolean {
                if (finished) return false
                val size = try { data.readInt() } catch (e: EOFException) { throw IOException("The backup file is incomplete.") }
                if (size < 16 || size > CHUNK + 16) throw NotABackupException()
                val sealed = ByteArray(size).also { data.readFully(it) }
                // Try "not last" first; if the tag fails, it must be the last chunk (or a bad password/file).
                val plain = open(sealed, last = false) ?: open(sealed, last = true)?.also { finished = true }
                    ?: throw if (index == 0) WrongPasswordException() else IOException("The backup file is damaged.")
                current = plain
                pos = 0
                index++
                return true
            }

            private fun open(sealed: ByteArray, last: Boolean): ByteArray? = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce(prefix, index)))
                cipher.updateAAD(aad(index, last))
                cipher.doFinal(sealed)
            } catch (e: AEADBadTagException) {
                null
            }

            override fun read(): Int {
                while (pos >= current.size) if (!next()) return -1
                return current[pos++].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos >= current.size) if (!next()) return -1
                val n = minOf(len, current.size - pos)
                System.arraycopy(current, pos, b, off, n)
                pos += n
                return n
            }

            override fun close() = input.close()
        }
    }

    private fun nonce(prefix: ByteArray, index: Int): ByteArray =
        ByteBuffer.allocate(12).put(prefix).putInt(index).array()

    private fun aad(index: Int, last: Boolean): ByteArray =
        ByteBuffer.allocate(9).put(MAGIC[0]).putInt(index).put(if (last) 1 else 0).put(VERSION).put(0).put(0).array()
}
