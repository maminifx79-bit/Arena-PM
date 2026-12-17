package ir.projectmanager

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

object Wav {
    const val BYTES_PER_SECOND = 32_000
    const val MAX_BYTES = 300 * BYTES_PER_SECOND

    fun header(size: Int): ByteArray {
        require(size in 0..MAX_BYTES && size % 2 == 0)
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + size); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(16000); putInt(BYTES_PER_SECOND)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(size)
        }.array()
    }

    fun wrapPcm(pcm: ByteArray): ByteArray {
        val h = header(pcm.size)
        return ByteArray(h.size + pcm.size).also {
            h.copyInto(it, 0)
            pcm.copyInto(it, h.size)
        }
    }

    fun finish(file: File) {
        RandomAccessFile(file, "rw").use { it.write(header(it.length().toInt() - 44)) }
    }
}

fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
