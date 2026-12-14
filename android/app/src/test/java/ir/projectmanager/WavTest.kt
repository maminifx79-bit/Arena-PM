package ir.projectmanager

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WavTest {
    @Test fun headerMatchesPcm() {
        val h = ByteBuffer.wrap(Wav.header(9600000)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44, h.capacity())
        assertEquals(9600036, h.getInt(4))
        assertEquals(16000, h.getInt(24))
        assertEquals(32000, h.getInt(28))
        assertEquals(9600000, h.getInt(40))
        assertThrows(IllegalArgumentException::class.java) { Wav.header(9600002) }
        assertThrows(IllegalArgumentException::class.java) { Wav.header(101) }
    }
}
