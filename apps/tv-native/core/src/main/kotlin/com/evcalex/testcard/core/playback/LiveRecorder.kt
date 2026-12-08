package com.evcalex.testcard.core.playback

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/*
 * Live rewind's recorder (docs/superpowers/specs/2026-10-21-live-rewind-design.md): it owns the channel's one connection,
 * writes what arrives into a rolling run of chunk files, and serves any held byte to the player through [Reader]. "Live" is
 * reading the newest end; a pause just lets the reader fall behind while the recording goes on.
 */

/** Below this many chunks (about 30 MB) the buffer is not worth having: play the channel directly. */
const val MIN_BUFFER_CHUNKS = 20

/** The bitrate assumed until the stream's own is measured: high, so the first guess never holds more than the disk allows. */
private const val GUESS_BYTES_PER_SECOND = 1_000_000L

/** How long the stream is timed before the buffer is sized to its real bitrate. */
private const val MEASURE_AFTER_MS = 20_000L

/** A connection that drops after it delivered is opened again this many times in a row before the recording gives up. */
private const val RECONNECTS = 3

private const val READ_BYTES = 64 * 1024

/** A connection whose first megabyte holds no transport packets is not a stream this can record (an HLS playlist, say). */
private const val MAX_SYNC_SCAN = 1L shl 20
private const val WAIT_SLICE_MS = 250L

/** Whether [freeBytes] of disk can carry a buffer worth having. */
fun canBuffer(minutes: Int, freeBytes: Long) = capacityChunks(minutes * 60, GUESS_BYTES_PER_SECOND, freeBytes) >= MIN_BUFFER_CHUNKS

/** Where a transport stream's packets start in [bytes]: three 0x47 sync bytes 188 apart, or -1 if not found. */
fun tsSyncOffset(bytes: ByteArray, length: Int): Int {
    for (at in 0 until length) {
        if (at + 2 * TS_PACKET_BYTES >= length) return -1
        if (bytes[at] == SYNC && bytes[at + TS_PACKET_BYTES] == SYNC && bytes[at + 2 * TS_PACKET_BYTES] == SYNC) return at
    }
    return -1
}

private const val SYNC = 0x47.toByte()

/**
 * Records one live stream into [dir] for up to [minutes] (cut to what [freeBytes] allows at the measured bitrate). [open]
 * connects; it is called again after a drop. [onFailed] is told, once, when the recording stops for good on an error:
 * `beforeData` means nothing was ever recorded, so the channel should simply be played directly instead.
 */
class LiveRecorder(
    private val dir: File,
    private val minutes: Int,
    private val freeBytes: Long,
    private val open: () -> InputStream,
    private val onFailed: (error: IOException, beforeData: Boolean) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Object()
    private val index = LiveBufferIndex(capacityChunks(minutes * 60, GUESS_BYTES_PER_SECOND, freeBytes))

    @Volatile private var stopped = false
    @Volatile private var ended = false
    @Volatile private var failure: IOException? = null
    @Volatile private var stream: InputStream? = null
    private var thread: Thread? = null

    /** Bytes recorded so far. */
    val written: Long get() = synchronized(lock) { index.written }

    /** The recording stopped on an error (after [Reader] has handed out every byte it held). */
    val failed: Boolean get() = failure != null

    fun start() {
        dir.deleteRecursively()
        dir.mkdirs()
        thread = Thread(::record, "live-recorder").also { it.isDaemon = true; it.start() }
    }

    /** Stops recording, wakes every reader and deletes the files. */
    fun stop() {
        stopped = true
        runCatching { stream?.close() }
        thread?.interrupt()
        synchronized(lock) { lock.notifyAll() }
        runCatching { thread?.join(2_000) }
        dir.deleteRecursively()
    }

    /** Where to read from to be [secondsBack] behind live. */
    fun offsetFor(secondsBack: Int): Long = synchronized(lock) { index.offsetFor(secondsBack, now()) }

    /** How many seconds back the buffer reaches. */
    fun heldSeconds(): Int = synchronized(lock) { index.heldSeconds(now()) }

    private fun chunkFile(chunk: Long) = File(dir, "$chunk.ts")

    // The recording thread's own state.
    private var file: RandomAccessFile? = null
    private var fileChunk = -1L
    private var firstByteAt = 0L
    private var measured = false
    private val buffer = ByteArray(READ_BYTES)

    private fun record() {
        var reconnects = 0
        try {
            while (!stopped) {
                val delivered = try {
                    if (copy()) { ended = true; return }
                    true
                } catch (error: DiskError) {
                    throw error
                } catch (error: IOException) {
                    if (stopped) return
                    // A drop once something was recorded is opened again, a few times in a row, as the player itself would.
                    if (index.written == 0L || reconnects >= RECONNECTS) throw error
                    false
                }
                reconnects = if (delivered) 0 else reconnects + 1
                Thread.sleep(1_000)
            }
        } catch (error: InterruptedException) {
            // Stopped.
        } catch (error: IOException) {
            if (!stopped) fail(error)
        } finally {
            runCatching { file?.close() }
            synchronized(lock) { lock.notifyAll() }
        }
    }

    /** One connection, copied into the buffer until it ends (true) or drops after delivering (false); an error before any byte throws. */
    private fun copy(): Boolean {
        val input = open()
        stream = input
        var synced = false
        var pending = 0
        var delivered = false
        var scanned = 0L
        input.use {
            while (!stopped) {
                val count = try { input.read(buffer, pending, buffer.size - pending) } catch (error: IOException) { if (delivered || stopped) return false else throw error }
                if (count < 0) {
                    if (index.written == 0L) throw IOException("The channel sent nothing")
                    return true
                }
                var from = 0
                var length = pending + count
                // The first bytes of a connection are cut to the first packet edge, so the recording starts on one.
                if (!synced) {
                    scanned += count
                    val at = tsSyncOffset(buffer, length)
                    if (at < 0 && scanned > MAX_SYNC_SCAN) throw IOException("Not a transport stream")
                    if (at < 0) { pending = if (length >= buffer.size) 0 else length; continue }
                    synced = true
                    from = at
                    length -= at
                }
                pending = 0
                delivered = true
                write(from, length)
            }
        }
        return false
    }

    private fun write(from: Int, total: Int) {
        var offset = from
        var length = total
        while (length > 0) {
            val position = synchronized(lock) { index.written }
            val chunk = position / CHUNK_BYTES
            val part = Math.min((CHUNK_BYTES - position % CHUNK_BYTES).toInt(), length)
            try {
                if (chunk != fileChunk) {
                    file?.close()
                    file = RandomAccessFile(chunkFile(chunk), "rw")
                    fileChunk = chunk
                }
                file!!.write(buffer, offset, part)
            } catch (error: IOException) {
                throw DiskError(error)
            }
            val t = now()
            if (firstByteAt == 0L) firstByteAt = t
            val dropBelow = synchronized(lock) {
                index.append(part, t)
                if (!measured && t - firstByteAt >= MEASURE_AFTER_MS) {
                    measured = true
                    val perSecond = index.written * 1000 / (t - firstByteAt)
                    index.maxChunks = Math.max(MIN_BUFFER_CHUNKS, Math.min(index.maxChunks, capacityChunks(minutes * 60, perSecond, freeBytes)))
                }
                lock.notifyAll()
                index.oldest / CHUNK_BYTES
            }
            dropOlderThan(dropBelow)
            offset += part
            length -= part
        }
    }

    private var dropped = 0L
    private fun dropOlderThan(chunk: Long) {
        while (dropped < chunk) { chunkFile(dropped).delete(); dropped += 1 }
    }

    private fun fail(error: IOException) {
        val beforeData = synchronized(lock) { index.written == 0L }
        failure = error
        synchronized(lock) { lock.notifyAll() }
        onFailed(error, beforeData)
    }

    /** A write to the buffer failed: the disk, not the provider. */
    class DiskError(cause: IOException) : IOException("Couldn't write the rewind buffer", cause)

    /**
     * Reads the recording from [start], waiting at the newest end for more. A read that falls behind the oldest held byte
     * skips ahead to it. Ends (-1) when the stream ended or the recorder was stopped; throws the recorder's error once the
     * bytes recorded before it are used up. An error before any byte keeps it waiting, for the screen to play directly.
     */
    inner class Reader(start: Long) {
        var position = start
            private set
        private var file: RandomAccessFile? = null
        private var fileChunk = -1L

        fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (true) {
                val available: Long
                synchronized(lock) {
                    while (true) {
                        if (stopped) return -1
                        if (position < index.oldest) position = index.oldest
                        if (index.written > position) break
                        if (ended) return -1
                        val error = failure
                        if (error != null && index.written > 0) throw error
                        if (Thread.interrupted()) throw InterruptedIOException()
                        try { lock.wait(WAIT_SLICE_MS) } catch (error: InterruptedException) { throw InterruptedIOException() }
                    }
                    available = index.written - position
                }
                val chunk = position / CHUNK_BYTES
                val within = position % CHUNK_BYTES
                val part = Math.min(Math.min(length.toLong(), available), CHUNK_BYTES - within).toInt()
                try {
                    if (chunk != fileChunk) {
                        file?.close()
                        file = RandomAccessFile(chunkFile(chunk), "r")
                        fileChunk = chunk
                    }
                    val handle = file!!
                    handle.seek(within)
                    val count = handle.read(target, offset, part)
                    if (count <= 0) continue
                    position += count
                    return count
                } catch (error: FileNotFoundException) {
                    // Dropped as the buffer rolled on between the check and the open: go round again from the oldest byte.
                    file = null
                    fileChunk = -1
                    synchronized(lock) { position = Math.max(position, index.oldest) }
                    if (stopped) return -1
                }
            }
        }

        fun close() { runCatching { file?.close() }; file = null; fileChunk = -1 }
    }
}
