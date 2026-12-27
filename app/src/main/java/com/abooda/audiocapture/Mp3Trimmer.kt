package com.abooda.audiocapture

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Trims an MP3 without leaving the MP3 world: decode with the platform decoder,
 * re-encode the kept range with the bundled LAME encoder.
 */
object Mp3Trimmer {

    fun trim(input: File, output: File, startMs: Long, endMs: Long): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var stream: FileOutputStream? = null
        return try {
            extractor.setDataSource(input.absolutePath)
            var track = -1
            var mime: String? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) {
                    track = i
                    mime = m
                    break
                }
            }
            if (track < 0 || mime == null) return false
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val dec = MediaCodec.createDecoderByType(mime)
            codec = dec
            dec.configure(format, null, null, 0)
            dec.start()

            val outStream = FileOutputStream(output)
            stream = outStream
            val sink = outStream
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var encoderReady = false
            var channels = 2
            var sampleRate = 44100

            fun encode(shorts: ShortArray, frames: Int) {
                if (frames <= 0) return
                Mp3Encoder.write(shorts, frames) { bytes, len -> sink.write(bytes, 0, len) }
            }

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = dec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = dec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        val ob: ByteBuffer = dec.getOutputBuffer(outIdx)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val shorts = ShortArray(info.size / 2)
                        ob.order(ByteOrder.nativeOrder()).asShortBuffer().get(shorts)
                        if (!encoderReady) {
                            val of = dec.outputFormat
                            channels = runCatching { of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)
                            sampleRate = runCatching { of.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44100)
                            if (channels < 1) channels = 2
                            Mp3Encoder.start(sampleRate, channels, 192)
                            encoderReady = true
                        }
                        val frameUs = info.presentationTimeUs
                        if (frameUs >= endMs * 1000L) {
                            outputDone = true
                        } else if (frameUs >= startMs * 1000L) {
                            val frames = shorts.size / channels
                            encode(shorts, frames)
                        }
                    }
                    dec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !encoderReady) {
                    val of = dec.outputFormat
                    channels = runCatching { of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)
                    sampleRate = runCatching { of.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44100)
                    if (channels < 1) channels = 2
                    Mp3Encoder.start(sampleRate, channels, 192)
                    encoderReady = true
                }
            }

            if (encoderReady) {
                Mp3Encoder.finish { bytes, len -> sink.write(bytes, 0, len) }
            }
            sink.flush()
            encoderReady
        } catch (t: Throwable) {
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { stream?.close() }
        }
    }
}
