package com.evcalex.testcard.tv.platform

import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.evcalex.testcard.core.playback.LiveRecorder
import com.evcalex.testcard.core.playback.canBuffer
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Live rewind on the device (issue #34, docs/superpowers/specs/2026-10-21-live-rewind-design.md): the recorder's connection and
 * files, and the Media3 source that plays from them.
 */
object LiveRewind {
    /** How far back the buffer reaches, disk allowing. Short enough for the oldest Fire Stick's free space. */
    const val MINUTES = 15

    /** A provider that sends nothing for this long has dropped the channel. */
    private const val STALL_SECONDS = 15L

    @Volatile private var stopping: Thread? = null
    @Volatile private var cleaned = false

    /**
     * A recorder for [url], or null when the disk cannot carry a buffer worth having. Not started. [onFailed] runs on the
     * recorder's thread.
     */
    fun recorder(context: Context, http: OkHttpClient, url: String, onFailed: (IOException, beforeData: Boolean) -> Unit): LiveRecorder? {
        val root = File(context.cacheDir, "live-buffer")
        // Left over from a run that did not end cleanly.
        if (!cleaned) { cleaned = true; root.deleteRecursively() }
        val free = runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L)
        if (!canBuffer(MINUTES, free)) return null
        val client = http.newBuilder().readTimeout(STALL_SECONDS, TimeUnit.SECONDS).build()
        return LiveRecorder(File(root, System.nanoTime().toString()), MINUTES, free, open = {
            // Many accounts allow one stream: the last channel's connection must be gone before this one opens.
            awaitStopped()
            val response = client.newCall(Request.Builder().url(url).header("User-Agent", "node").build()).execute()
            if (!response.isSuccessful) {
                response.close()
                throw IOException("Response code: ${response.code}")
            }
            response.body.byteStream()
        }, onFailed = onFailed)
    }

    /** Stops [recorder] off the main thread (closing its connection reads from the socket). */
    fun stop(recorder: LiveRecorder) {
        val thread = Thread({ recorder.stop() }, "live-recorder-stop")
        stopping = thread
        thread.start()
    }

    /** Waits (a little) for the last recorder to let go of its connection. Not on the main thread. */
    fun awaitStopped() {
        runCatching { stopping?.join(3_000) }
    }

    /** A source that plays the recording from byte [start]. */
    fun source(recorder: LiveRecorder, start: Long): MediaSource =
        ProgressiveMediaSource.Factory({ BufferDataSource(recorder, start) }).createMediaSource(MediaItem.fromUri("testcard-buffer://live/$start"))

    private class BufferDataSource(private val recorder: LiveRecorder, private val start: Long) : BaseDataSource(true) {
        private var reader: LiveRecorder.Reader? = null
        private var uri: Uri? = null
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            transferInitializing(dataSpec)
            reader = recorder.Reader(start + dataSpec.position)
            opened = true
            transferStarted(dataSpec)
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = checkNotNull(reader).read(buffer, offset, length)
            if (count < 0) return C.RESULT_END_OF_INPUT
            bytesTransferred(count)
            return count
        }

        override fun getUri(): Uri? = uri

        override fun close() {
            reader?.close()
            reader = null
            uri = null
            if (opened) { opened = false; transferEnded() }
        }
    }
}
