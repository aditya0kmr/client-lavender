package com.lavender.client

import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.voice.BoundedPcmBuffer
import com.lavender.client.voice.VoiceActivityMath
import com.lavender.client.voice.VoiceAudioSpec
import com.lavender.client.voice.VoiceStateTracker
import com.lavender.client.voice.WavParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceLoopControllerTest {
    @Test
    fun boundedPcmBufferEnforces15Second480KbCap() {
        val buf = BoundedPcmBuffer()
        val chunk = ByteArray(100_000) { 1 }
        assertTrue(buf.append(chunk)) // 100k
        assertTrue(buf.append(chunk)) // 200k
        assertTrue(buf.append(chunk)) // 300k
        assertTrue(buf.append(chunk)) // 400k
        assertFalse(buf.append(chunk)) // hits 480k cap
        assertEquals(VoiceAudioSpec.MAX_PCM_BYTES, buf.size())
    }

    @Test
    fun wavParserExtractsSampleRateAndPcm() {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + 100)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(22050)
        header.putInt(44100)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(100)
        val wav = header.array() + ByteArray(100) { 7 }

        val parsed = WavParser.parse(wav)
        assertNotNull(parsed)
        assertEquals(22050, parsed!!.sampleRateHz)
        assertEquals(100, parsed.pcmData.size)
        assertNull(WavParser.parse(ByteArray(10)))
    }

    @Test
    fun voiceStateTrackerTransitionsListeningSpeakingIdleAndBargeIn() {
        val tracker = VoiceStateTracker()
        assertEquals(ANHMSCharacterState.IDLE, tracker.current)
        assertEquals(ANHMSCharacterState.ATTENTIVE, tracker.onStartListening())
        assertEquals(ANHMSCharacterState.SPEAKING, tracker.onStartSpeaking())
        assertEquals(ANHMSCharacterState.IDLE, tracker.onFinishOrBargeIn())
    }

    @Test
    fun pcm16RmsDetectsSilenceVsSpeech() {
        val silence = ByteArray(100)
        assertEquals(0.0, VoiceActivityMath.computePcm16Rms(silence), 0.01)

        // 16-bit little-endian sample = 2000 (0x07D0 -> D0, 07)
        val loud = ByteArray(100)
        for (i in loud.indices step 2) {
            loud[i] = 0xD0.toByte()
            loud[i + 1] = 0x07.toByte()
        }
        val rms = VoiceActivityMath.computePcm16Rms(loud)
        assertTrue(rms > VoiceActivityMath.SPEECH_RMS_THRESHOLD)
    }
}
