package com.example.enhancement

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Genuine pure-Kotlin overlapping STFT (Radix-2 Cooley-Tukey FFT, N=256, 50% Hann overlap)
 * spectral-gate / Wiener-style audio denoiser.
 * - Tracks per-bin noise floor adaptively from quiet frames.
 * - Smooth gain floor prevents robotic "musical noise" artifacts and preserves natural speech timbre.
 * - Zero external native dependencies; 100% deterministic and JVM unit-testable.
 */
object SpectralAudioDenoiser {
    const val FFT_SIZE = 256
    const val HOP_SIZE = FFT_SIZE / 2

    // Root-Hann (sine) window: w(n)^2 + w(n + N/2)^2 == 1.0 exactly at 50% overlap!
    private val sineWindow = DoubleArray(FFT_SIZE) { i ->
        sin(PI * (i + 0.5) / FFT_SIZE)
    }

    /**
     * In-place iterative Radix-2 Cooley-Tukey FFT / IFFT.
     * Length of [re] and [im] must be a power of 2.
     */
    fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean = false) {
        val n = re.size
        require(n > 0 && (n and (n - 1)) == 0 && im.size == n) { "FFT size must be power of 2" }

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        val sign = if (inverse) 1.0 else -1.0
        var len = 2
        while (len <= n) {
            val angle = sign * 2.0 * PI / len
            val wLenRe = cos(angle)
            val wLenIm = sin(angle)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                val half = len shr 1
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }

        if (inverse) {
            val invN = 1.0 / n
            for (i in 0 until n) {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }

    /**
     * Stateful single-channel streaming spectral denoiser preserving continuity across Media3 buffers.
     */
    class ChannelDenoiser(private val strength: Float, private val sampleRateHz: Int) {
        private val noiseFloor = DoubleArray(FFT_SIZE / 2 + 1) { 0.002 }
        private val prevGain = DoubleArray(FFT_SIZE / 2 + 1) { 1.0 }
        private val inRing = DoubleArray(FFT_SIZE)
        private val outAccum = DoubleArray(FFT_SIZE)
        private val re = DoubleArray(FFT_SIZE)
        private val im = DoubleArray(FFT_SIZE)
        private var hopPos = 0
        private var framesSeen = 0

        fun processSample(x: Double): Double {
            // Shift new sample into frame ring buffer
            inRing[FFT_SIZE - HOP_SIZE + hopPos] = x
            val outSample = outAccum[hopPos]
            outAccum[hopPos] = 0.0
            hopPos++

            if (hopPos >= HOP_SIZE) {
                // Shift outAccum left FIRST so previous tail becomes [0..HOP-1], then overlap-add new frame!
                System.arraycopy(outAccum, HOP_SIZE, outAccum, 0, FFT_SIZE - HOP_SIZE)
                for (i in FFT_SIZE - HOP_SIZE until FFT_SIZE) outAccum[i] = 0.0
                processFrame()
                // Shift input ring left for next hop
                System.arraycopy(inRing, HOP_SIZE, inRing, 0, FFT_SIZE - HOP_SIZE)
                hopPos = 0
            }
            return outSample
        }

        private fun processFrame() {
            framesSeen++
            for (i in 0 until FFT_SIZE) {
                re[i] = inRing[i] * sineWindow[i]
                im[i] = 0.0
            }
            fft(re, im, inverse = false)

            val half = FFT_SIZE / 2
            val s = strength.coerceIn(0f, 1f).toDouble()
            // Suppress low rumble below ~80Hz gently while preserving vocal body (120Hz+)
            val lowCutBin = ((80.0 * FFT_SIZE) / sampleRateHz.coerceAtLeast(8000)).roundToInt().coerceAtLeast(1)
            val minGain = 0.14 + (1.0 - s) * 0.45 // avoids robotic musical-noise dropout
            val oversub = 1.0 + s * 1.4

            for (k in 0..half) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                if (framesSeen <= 8) {
                    // Seed noise floor conservatively from opening quiet energy
                    noiseFloor[k] = if (framesSeen == 1) mag else min(noiseFloor[k], mag * 0.9 + noiseFloor[k] * 0.1)
                } else if (mag < noiseFloor[k] * 1.35) {
                    noiseFloor[k] = noiseFloor[k] * 0.92 + mag * 0.08
                } else {
                    // Very slow upward drift prevents getting permanently stuck on absolute zero
                    noiseFloor[k] = noiseFloor[k] * 0.9985 + mag * 0.0015
                }

                val targetGain = if (k < lowCutBin) {
                    0.18
                } else {
                    val snr = if (noiseFloor[k] > 1e-7) (mag * mag) / (noiseFloor[k] * noiseFloor[k]) else 10.0
                    val wiener = ((snr - oversub) / max(snr, 1e-4)).coerceIn(minGain, 1.0)
                    wiener
                }
                // Temporal gain smoothing reduces warbling artifacts on speech tails
                val smoothed = prevGain[k] * 0.55 + targetGain * 0.45
                prevGain[k] = smoothed

                re[k] *= smoothed
                im[k] *= smoothed
                if (k in 1 until half) {
                    re[FFT_SIZE - k] *= smoothed
                    im[FFT_SIZE - k] *= smoothed
                }
            }

            fft(re, im, inverse = true)
            // 50%-overlap root-Hann WOLA sums exactly to 1.0 gain
            for (i in 0 until FFT_SIZE) {
                outAccum[i] += re[i] * sineWindow[i]
            }
        }
    }

    /**
     * Convenience pure-Kotlin mono/interleaved PCM denoiser for deterministic unit testing.
     */
    fun denoiseMonoPcm(samples: ShortArray, sampleRateHz: Int, strength: Float): ShortArray {
        if (strength < 0.01f || samples.isEmpty()) return samples.copyOf()
        val denoiser = ChannelDenoiser(strength, sampleRateHz)
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val y = denoiser.processSample(samples[i] / 32768.0)
            val limited = if (abs(y) > 0.92) {
                val sign = if (y >= 0.0) 1.0 else -1.0
                sign * (0.92 + 0.07 * tanh((abs(y) - 0.92) / 0.2))
            } else y
            out[i] = (limited.coerceIn(-1.0, 0.9999) * 32767.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }
}

/**
 * Media3 AudioProcessor wrapping the genuine STFT/FFT spectral noise reduction algorithm.
 */
@UnstableApi
class RuhiSpectralDenoiseAudioProcessor(
    private val strength: Float
) : BaseAudioProcessor() {

    private var denoisers: List<SpectralAudioDenoiser.ChannelDenoiser> = emptyList()
    private var channels = 1
    private var sampleRateHz = 48_000

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (strength < 0.01f || inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        sampleRateHz = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        denoisers = List(channels) { SpectralAudioDenoiser.ChannelDenoiser(strength, sampleRateHz) }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val outBuf = replaceOutputBuffer(remaining)
        outBuf.order(ByteOrder.LITTLE_ENDIAN)
        val origOrder = inputBuffer.order()
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        val shortCount = remaining / 2
        var ch = 0
        for (i in 0 until shortCount) {
            val s = inputBuffer.short / 32768.0
            val y = if (ch < denoisers.size) denoisers[ch].processSample(s) else s
            val clamped = (y.coerceIn(-0.999, 0.999) * 32767.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            outBuf.putShort(clamped)
            ch++
            if (ch >= channels) ch = 0
        }
        inputBuffer.order(origOrder)
        outBuf.flip()
    }

    @Deprecated("Deprecated in Java")
    override fun onFlush() {
        denoisers = List(channels) { SpectralAudioDenoiser.ChannelDenoiser(strength, sampleRateHz) }
    }

    override fun onReset() {
        denoisers = emptyList()
    }
}
