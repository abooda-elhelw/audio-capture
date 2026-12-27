package com.abooda.audiocapture

/** Thin wrapper over the LAME encoder built in cpp/mp3_jni.c. */
object Mp3Encoder {
    init { System.loadLibrary("mp3enc") }

    private external fun open(sampleRate: Int, channels: Int, bitrate: Int): Boolean
    private external fun encode(pcm: ShortArray, samplesPerChannel: Int, out: ByteArray): Int
    private external fun flush(out: ByteArray): Int
    private external fun close()

    private const val OUT_SIZE = 7200 * 4

    fun start(sampleRate: Int, channels: Int, bitrate: Int = 192): Boolean =
        open(sampleRate, channels, bitrate)

    fun write(pcm: ShortArray, samplesPerChannel: Int, sink: (ByteArray, Int) -> Unit) {
        val out = ByteArray(OUT_SIZE)
        val n = encode(pcm, samplesPerChannel, out)
        if (n > 0) sink(out, n)
    }

    fun finish(sink: (ByteArray, Int) -> Unit) {
        val out = ByteArray(OUT_SIZE)
        val n = flush(out)
        if (n > 0) sink(out, n)
        close()
    }
}
