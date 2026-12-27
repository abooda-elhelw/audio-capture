package com.abooda.audiocapture

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/**
 * The six voices. Each one is a pitch shift plus a colour of its own, applied to the
 * decoded recording and written back out as MP3 with the bundled LAME encoder.
 */
object VoiceFx {
    const val NONE = 0
    const val CHILD = 1
    const val WOMAN = 2
    const val MAN = 3
    const val ROBOT = 4
    const val OLD = 5
    const val MONSTER = 6

    fun apply(input: File, output: File, preset: Int): Boolean {
        if (preset == NONE) return false
        val pcm = decode(input) ?: return false
        val data = pcm.first
        val channels = pcm.second
        val rate = pcm.third

        val out = when (preset) {
            CHILD -> pitchShift(data, channels, 1.34f)
            WOMAN -> pitchShift(data, channels, 1.17f)
            MAN -> pitchShift(data, channels, 0.88f)
            ROBOT -> ringMod(data, channels, rate, 48f)
            OLD -> tremolo(lowPass(pitchShift(data, channels, 0.86f), channels, 0.28f), channels, rate, 5.5f)
            MONSTER -> softClip(lowPass(pitchShift(data, channels, 0.74f), channels, 0.22f), channels)
            else -> data
        }
        return encode(out, channels, rate, output)
    }

    // ---- decode / encode ----

    private fun decode(input: File): Triple<ShortArray, Int, Int>? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(input.absolutePath)
            var track = -1
            var mime: String? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { track = i; mime = m; break }
            }
            if (track < 0 || mime == null) return null
            extractor.selectTrack(track)
            val dec = MediaCodec.createDecoderByType(mime)
            codec = dec
            dec.configure(extractor.getTrackFormat(track), null, null, 0)
            dec.start()

            var channels = 2
            var rate = 44100
            var outChunk: ShortArray? = null
            val builder = ArrayList<ShortArray>(1024)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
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
                        val ob = dec.getOutputBuffer(outIdx)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val chunk = ShortArray(info.size / 2)
                        ob.order(ByteOrder.nativeOrder()).asShortBuffer().get(chunk)
                        builder.add(chunk)
                        outChunk = chunk
                    }
                    dec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = dec.outputFormat
                    channels = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)
                    rate = runCatching { f.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44100)
                }
            }
            if (outChunk == null) return null
            var total = 0
            for (c in builder) total += c.size
            val all = ShortArray(total)
            var pos = 0
            for (c in builder) {
                c.copyInto(all, pos)
                pos += c.size
            }
            Triple(all, channels, rate)
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun encode(data: ShortArray, channels: Int, rate: Int, output: File): Boolean {
        val stream = FileOutputStream(output)
        return try {
            if (!Mp3Encoder.start(rate, channels, 192)) return false
            var offset = 0
            val step = 1152 * channels
            while (offset < data.size) {
                val n = min(step, data.size - offset)
                val chunk = ShortArray(n)
                data.copyInto(chunk, 0, offset, offset + n)
                Mp3Encoder.write(chunk, n / channels) { bytes, len -> stream.write(bytes, 0, len) }
                offset += n
            }
            Mp3Encoder.finish { bytes, len -> stream.write(bytes, 0, len) }
            stream.flush()
            true
        } catch (t: Throwable) {
            false
        } finally {
            runCatching { stream.close() }
        }
    }

    // ---- effects ----

    /** Changes pitch without changing length: resample, then overlap-add back to the old duration. */
    private fun pitchShift(input: ShortArray, channels: Int, ratio: Float): ShortArray {
        val frames = input.size / channels
        if (frames < 64) return input
        val resampledFrames = (frames / ratio).toInt().coerceAtLeast(1)
        val resampled = ShortArray(resampledFrames * channels)
        for (i in 0 until resampledFrames) {
            val src = i * ratio
            val i0 = src.toInt().coerceAtMost(frames - 1)
            val i1 = (i0 + 1).coerceAtMost(frames - 1)
            val frac = src - i0
            for (c in 0 until channels) {
                val a = input[i0 * channels + c].toFloat()
                val b = input[i1 * channels + c].toFloat()
                resampled[i * channels + c] = (a + (b - a) * frac).toInt().toShort()
            }
        }
        return stretch(resampled, channels, frames)
    }

    /** Overlap-add time stretch back to the wanted frame count. */
    private fun stretch(input: ShortArray, channels: Int, targetFrames: Int): ShortArray {
        val inFrames = input.size / channels
        if (inFrames < 64) return input
        val frame = 512
        val outHop = frame / 2
        val ratio = targetFrames.toDouble() / inFrames.toDouble()
        val inHop = (outHop / ratio).coerceAtLeast(1.0)
        val acc = FloatArray(targetFrames * channels)
        val norm = FloatArray(targetFrames)
        val win = FloatArray(frame) { i -> (0.5 - 0.5 * kotlin.math.cos(2.0 * PI * i / (frame - 1))).toFloat() }

        var outPos = 0
        var srcPos = 0.0
        while (outPos + frame <= targetFrames) {
            val base = srcPos.toInt()
            if (base + frame >= inFrames) break
            for (i in 0 until frame) {
                val w = win[i]
                val srcFrame = base + i
                for (c in 0 until channels) {
                    acc[(outPos + i) * channels + c] += input[srcFrame * channels + c] * w
                }
                norm[outPos + i] += w
            }
            outPos += outHop
            srcPos += inHop
        }
        val out = ShortArray(targetFrames * channels)
        for (i in 0 until targetFrames) {
            val n = norm[i]
            for (c in 0 until channels) {
                val v = if (n > 0.0001f) acc[i * channels + c] / n else 0f
                out[i * channels + c] = v.toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    private fun ringMod(input: ShortArray, channels: Int, rate: Int, freq: Float): ShortArray {
        val out = ShortArray(input.size)
        var phase = 0.0
        val step = 2.0 * PI * freq / rate
        for (i in 0 until input.size / channels) {
            val m = (0.55 + 0.45 * sin(phase)).toFloat()
            for (c in 0 until channels) {
                out[i * channels + c] = (input[i * channels + c] * m).toInt().coerceIn(-32768, 32767).toShort()
            }
            phase += step
        }
        return out
    }

    private fun tremolo(input: ShortArray, channels: Int, rate: Int, freq: Float): ShortArray {
        val out = ShortArray(input.size)
        var phase = 0.0
        val step = 2.0 * PI * freq / rate
        for (i in 0 until input.size / channels) {
            val m = (0.85 + 0.15 * sin(phase)).toFloat()
            for (c in 0 until channels) {
                out[i * channels + c] = (input[i * channels + c] * m).toInt().coerceIn(-32768, 32767).toShort()
            }
            phase += step
        }
        return out
    }

    private fun lowPass(input: ShortArray, channels: Int, alpha: Float): ShortArray {
        val out = ShortArray(input.size)
        val prev = FloatArray(channels)
        for (i in 0 until input.size / channels) {
            for (c in 0 until channels) {
                val v = input[i * channels + c].toFloat()
                prev[c] = prev[c] + alpha * (v - prev[c])
                out[i * channels + c] = prev[c].toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    private fun softClip(input: ShortArray, channels: Int): ShortArray {
        val out = ShortArray(input.size)
        for (i in input.indices) {
            val v = input[i] / 32768f
            out[i] = (tanh(v * 1.8) * 30000).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}
