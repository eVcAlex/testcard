package com.evcalex.testcard.core

import com.evcalex.testcard.core.playback.CHUNK_BYTES
import com.evcalex.testcard.core.playback.LiveRecorder
import com.evcalex.testcard.core.playback.TS_PACKET_BYTES
import com.evcalex.testcard.core.playback.tsSyncOffset
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LiveRecorderTest {
    @TempDir lateinit var temp: File

    /** [count] transport packets, each a sync byte then its number, so any byte can be checked. */
    private fun packets(count: Int, first: Int = 0): ByteArray {
        val out = ByteArray(count * TS_PACKET_BYTES)
        for (p in 0 until count) {
            out[p * TS_PACKET_BYTES] = 0x47
            for (i in 1 until TS_PACKET_BYTES) out[p * TS_PACKET_BYTES + i] = ((first + p) % 120).toByte()
        }
        return out
    }

    private fun readAll(reader: LiveRecorder.Reader, bytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(10_000)
        while (out.size() < bytes) {
            val count = reader.read(buffer, 0, Math.min(buffer.size, bytes - out.size()))
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    @Test fun findsThePacketEdge() {
        val bytes = byteArrayOf(1, 2, 3) + packets(4)
        assertEquals(3, tsSyncOffset(bytes, bytes.size))
        assertEquals(-1, tsSyncOffset(ByteArray(1000), 1000))
    }

    @Test fun recordsTheStreamFromItsFirstPacketAndReadsItBack() {
        val stream = byteArrayOf(9, 9, 9, 9, 9) + packets(5000)
        val recorder = LiveRecorder(File(temp, "b"), 15, Long.MAX_VALUE / 4, { stream.inputStream() })
        recorder.start()
        val reader = recorder.Reader(0)
        val back = readAll(reader, stream.size - 5)
        assertArrayEquals(stream.copyOfRange(5, stream.size), back)
        // The stream ended: the reader says so instead of waiting.
        assertEquals(-1, reader.read(ByteArray(10), 0, 10))
        reader.close()
        recorder.stop()
        assertFalse(File(temp, "b").exists())
    }

    @Test fun aReaderAtTheNewestEndWaitsForMore() {
        val pipe = PipedOutputStream()
        val input = PipedInputStream(pipe, 1 shl 20)
        val recorder = LiveRecorder(File(temp, "w"), 15, Long.MAX_VALUE / 4, { input })
        recorder.start()
        val first = packets(100)
        pipe.write(first)
        pipe.flush()
        val reader = recorder.Reader(0)
        assertArrayEquals(first, readAll(reader, first.size))
        val later = packets(50, 100)
        Thread { Thread.sleep(300); pipe.write(later); pipe.flush() }.start()
        assertArrayEquals(later, readAll(reader, later.size))
        reader.close()
        recorder.stop()
        // Stopping wakes a waiting reader.
        assertEquals(-1, reader.read(ByteArray(10), 0, 10))
    }

    @Test fun theOldestChunksAreDroppedAndALateReaderSkipsAhead() {
        // Room for three chunks: free space is twice that, as the buffer keeps half the disk free.
        val dir = File(temp, "r")
        val stream = packets(CHUNK_BYTES / TS_PACKET_BYTES * 6 + 100)
        val recorder = LiveRecorder(dir, 15, 2L * 3 * CHUNK_BYTES, { stream.inputStream() })
        recorder.start()
        val end = stream.size.toLong()
        val deadline = System.currentTimeMillis() + 10_000
        while (recorder.written < end && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(end, recorder.written)
        assertTrue((dir.list()?.size ?: 0) <= 3, "kept ${dir.list()?.toList()}")
        val reader = recorder.Reader(0)
        val got = readAll(reader, 1000)
        // Six and a bit chunks written, three kept: chunks 4, 5 and the one being filled.
        assertEquals(4L * CHUNK_BYTES + 1000, reader.position)
        assertArrayEquals(stream.copyOfRange(4 * CHUNK_BYTES, 4 * CHUNK_BYTES + 1000), got)
        reader.close()
        recorder.stop()
    }

    @Test fun aChannelThatNeverAnswersIsReportedBeforeAnyData() {
        val told = CountDownLatch(1)
        var before = false
        val recorder = LiveRecorder(File(temp, "f"), 15, Long.MAX_VALUE / 4, { throw IOException("403") }, { _, beforeData -> before = beforeData; told.countDown() })
        recorder.start()
        assertTrue(told.await(5, TimeUnit.SECONDS))
        assertTrue(before)
        assertTrue(recorder.failed)
        recorder.stop()
    }

    @Test fun aDropAfterDataIsOpenedAgainAndTheRecordingRunsOn() {
        var opens = 0
        val parts = listOf(packets(200), packets(200, 200))
        val recorder = LiveRecorder(File(temp, "d"), 15, Long.MAX_VALUE / 4, {
            val part = parts.getOrNull(opens++) ?: throw IOException("gone")
            object : InputStream() {
                val bytes = part.inputStream()
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int = bytes.read(b, off, len).let { if (it < 0) throw IOException("reset") else it }
            }
        })
        recorder.start()
        val reader = recorder.Reader(0)
        val back = readAll(reader, 400 * TS_PACKET_BYTES)
        assertArrayEquals(parts[0] + parts[1], back)
        reader.close()
        recorder.stop()
    }
}
