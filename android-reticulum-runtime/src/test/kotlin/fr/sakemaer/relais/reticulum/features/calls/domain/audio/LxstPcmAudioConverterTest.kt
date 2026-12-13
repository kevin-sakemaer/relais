package fr.sakemaer.relais.reticulum.features.calls.domain.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LxstPcmAudioConverterTest {

    private fun shortToLe(vararg values: Short): ByteArray {
        val bb = ByteBuffer.allocate(values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { bb.putShort(it) }
        return bb.array()
    }

    private fun leToShorts(bytes: ByteArray): ShortArray {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(bytes.size / 2) { bb.short }
    }

    @Test
    fun monoPcm16ToStereoDuplicatesEachSampleAndIgnoresOddTrailingByte() {
        assertEquals(0, LxstPcmAudioConverter.monoPcm16ToStereo(ByteArray(0)).size)
        val mono = shortToLe(1000, -2000)
        val stereo = leToShorts(LxstPcmAudioConverter.monoPcm16ToStereo(mono))
        assertArrayEquals(shortArrayOf(1000, 1000, -2000, -2000), stereo)

        val oddBytes = byteArrayOf(0x34, 0x12, 0x7F)
        assertArrayEquals(shortArrayOf(0x1234, 0x1234), leToShorts(LxstPcmAudioConverter.monoPcm16ToStereo(oddBytes)))
    }

    @Test
    fun downmixInterleavedToMonoHandlesGuardConditionsAndMultiChannelAveraging() {
        val singleChannel = shortToLe(123, -456)
        assertArrayEquals(singleChannel, LxstPcmAudioConverter.downmixInterleavedToMonoPcm16(singleChannel, channels = 1))

        val tooShort = byteArrayOf(0x01)
        assertArrayEquals(tooShort, LxstPcmAudioConverter.downmixInterleavedToMonoPcm16(tooShort, channels = 2))

        // totalFrames == 0 when pcm has fewer bytes than 2 * channels
        assertEquals(0, LxstPcmAudioConverter.downmixInterleavedToMonoPcm16(shortToLe(100), channels = 2).size)

        val stereo = shortToLe(1000, 3000, -2000, -4000)
        assertArrayEquals(shortArrayOf(2000, -3000), leToShorts(LxstPcmAudioConverter.downmixInterleavedToMonoPcm16(stereo, channels = 2)))
    }

    @Test
    fun decodeLxstRawSupportsFloat16Float32AndRejectsInvalidFrames() {
        assertNull(LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(ByteArray(0)))
        assertNull(LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(byteArrayOf(0x00)))

        // Unsupported bitdepth codes (2 and 3)
        assertNull(LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(byteArrayOf((2 shl 6).toByte(), 0, 0, 0, 0)))
        assertNull(LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(byteArrayOf((3 shl 6).toByte(), 0, 0, 0, 0)))

        // Truncated payload where totalFrames == 0
        assertNull(LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(byteArrayOf(0x00, 0x01)))

        // Float16 stereo (bitdepthCode=0, channels=2 -> header = 0x01) with 0.5f (0x3800) & -0.5f (0xB800)
        val f16Frame = ByteBuffer.allocate(1 + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0x01.toByte())
            putShort(0x3800.toShort())
            putShort(0xB800.toShort())
        }.array()
        val decodedF16 = LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(f16Frame)
        assertNotNull(decodedF16)
        assertArrayEquals(shortArrayOf(0), leToShorts(decodedF16!!))

        // Float32 mono (bitdepthCode=1, channels=1 -> header = 0x40) with clamping test
        val f32Frame = ByteBuffer.allocate(1 + 8).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0x40.toByte())
            putFloat(2.0f)
            putFloat(-2.0f)
        }.array()
        val decodedF32 = LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(f32Frame)
        assertNotNull(decodedF32)
        assertArrayEquals(shortArrayOf(32767, -32768), leToShorts(decodedF32!!))
    }

    @Test
    fun halfToFloatCoversZerosSubnormalsNormalsInfAndNan() {
        assertEquals(0.0f, LxstPcmAudioConverter.halfToFloat(0x0000), 0.0f)
        assertEquals(-0.0f, LxstPcmAudioConverter.halfToFloat(0x8000), 0.0f)
        assertTrue(LxstPcmAudioConverter.halfToFloat(0x0001) > 0f)
        assertTrue(LxstPcmAudioConverter.halfToFloat(0x03FF) > 0f)
        assertEquals(6.1035156e-5f, LxstPcmAudioConverter.halfToFloat(0x0400), 1e-9f)
        assertEquals(1.0f, LxstPcmAudioConverter.halfToFloat(0x3C00), 1e-3f)
        assertEquals(1.5f, LxstPcmAudioConverter.halfToFloat(0x3E00), 1e-6f)
        assertEquals(-1.0f, LxstPcmAudioConverter.halfToFloat(0xBC00), 1e-3f)
        assertEquals(Float.POSITIVE_INFINITY, LxstPcmAudioConverter.halfToFloat(0x7C00), 0.0f)
        assertEquals(Float.NEGATIVE_INFINITY, LxstPcmAudioConverter.halfToFloat(0xFC00), 0.0f)
        assertTrue(LxstPcmAudioConverter.halfToFloat(0x7E00).isNaN())
    }
}
