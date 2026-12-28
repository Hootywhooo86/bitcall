package app.bitcall.ears

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor

/** Writes the call to an .m4a: you on the left, them on the right. */
class AacWriter(fd: FileDescriptor) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private val bytes = ByteArray(EarFormat.CHUNK_BYTES)
    private var track = -1
    private var frames = 0L
    private var closed = false

    init {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, EarFormat.RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, EarFormat.CHUNK_BYTES * 2)
        }
        try {
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: Exception) { codec.release(); muxer.release(); throw e }
    }

    @Synchronized fun write(you: ShortArray, them: ShortArray) {
        if (closed) return
        EarFormat.pack(you, them, bytes)
        if (feed(bytes.size, 0)) frames += EarFormat.CHUNK
        drain(false)
    }

    private fun feed(size: Int, flags: Int): Boolean {
        repeat(20) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val b = codec.getInputBuffer(i)!!
                b.clear()
                if (size > 0) b.put(bytes, 0, size)
                codec.queueInputBuffer(i, 0, size, frames * 1_000_000 / EarFormat.RATE, flags)
                return true
            }
            drain(false)
        }
        return false
    }

    private fun drain(toEnd: Boolean) {
        var idle = 0
        while (idle < 50) {
            val i = codec.dequeueOutputBuffer(info, if (toEnd) 10_000 else 0)
            when {
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                i >= 0 -> {
                    if (info.size > 0 && track >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(track, codec.getOutputBuffer(i)!!, info)
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                toEnd -> idle++
                else -> return
            }
        }
    }

    /** Finishes the file. False when there's nothing playable in it. */
    @Synchronized fun close(): Boolean {
        if (closed) return false
        closed = true
        val ok = runCatching { if (feed(0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)) drain(true); check(track >= 0); muxer.stop() }.isSuccess
        runCatching { codec.stop() }; codec.release()
        runCatching { muxer.release() }
        return ok
    }
}
