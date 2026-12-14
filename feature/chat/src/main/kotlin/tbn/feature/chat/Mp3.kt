package tbn.feature.chat

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** LAME 3.100 through JNI (libtbmp3.so), loaded the first time a voice message is recorded. */
@androidx.annotation.Keep
internal object Mp3 {
    init {
        System.loadLibrary("tbmp3")
    }

    @JvmStatic external fun open(rate: Int, kbps: Int): Long
    @JvmStatic external fun encode(handle: Long, pcm: ByteBuffer, samples: Int, out: ByteBuffer): Int
    @JvmStatic external fun flush(handle: Long, out: ByteBuffer): Int
    @JvmStatic external fun close(handle: Long)
}

/** 44.1 kHz is the one rate every device must record; mono 64 kbit/s CBR matches the site's .mp3 voice messages at half their size. */
private const val RATE = 44_100
private const val KBPS = 64
private const val MAX_SECONDS = 300

/**
 * Microphone straight to MP3: PCM16 mono from AudioRecord is encoded in 100 ms blocks on one audio-priority thread and written
 * as it comes, so nothing larger than a block is held and there is no intermediate WAV. Starts on construction.
 */
@SuppressLint("MissingPermission")
internal class Mp3Recorder(private val file: File) {
    private val block = RATE / 10
    private val record = AudioRecord(
        MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), block * 4),
    )
    private val handle = if (record.state == AudioRecord.STATE_INITIALIZED) Mp3.open(RATE, KBPS) else 0L
    val started = handle != 0L

    @Volatile private var stopping = false
    @Volatile private var failure: Throwable? = null

    private val worker = Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            val pcm = ByteBuffer.allocateDirect(block * 2).order(ByteOrder.nativeOrder())
            // LAME's documented worst case for one call: 1.25 × samples + 7200 bytes.
            val out = ByteBuffer.allocateDirect(block * 5 / 4 + 7200)
            FileOutputStream(file).channel.use { channel ->
                fun write(bytes: Int) {
                    check(bytes >= 0) { "LAME error $bytes" }
                    out.clear().limit(bytes)
                    while (out.hasRemaining()) channel.write(out)
                }
                record.startRecording()
                var samples = 0
                while (!stopping && samples < RATE * MAX_SECONDS) {
                    pcm.clear()
                    val read = record.read(pcm, block * 2)
                    check(read >= 0) { "AudioRecord error $read" }
                    samples += read / 2
                    write(Mp3.encode(handle, pcm, read / 2, out))
                }
                record.stop()
                write(Mp3.flush(handle, out))
            }
        } catch (e: Throwable) {
            failure = e
        }
    }, "mp3")

    private var released = false

    init {
        if (started) worker.start() else release()
    }

    /** Ends the recording; true when the file holds a complete MP3. */
    fun finish(): Boolean {
        if (!started) return false
        stopping = true
        worker.join()
        release()
        return failure == null && file.length() > 0
    }

    fun cancel() {
        finish()
        file.delete()
    }

    /** Once only: a second lame_close would free the encoder twice. */
    @Synchronized
    private fun release() {
        if (released) return
        released = true
        record.release()
        if (handle != 0L) Mp3.close(handle)
    }
}
