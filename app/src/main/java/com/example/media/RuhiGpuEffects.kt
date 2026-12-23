package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.GLES20
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.StaticOverlaySettings
import com.example.domain.AudioEditConfig
import com.example.domain.ColorGradeParams
import com.example.domain.TextAlignment
import com.example.domain.TextFontStyle
import com.example.domain.TextOverlayLayer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Genuine OpenGL ES 2.0 colour grading, white-balance, tonal recovery, skin-tone protection,
 * vibrance, gamma, and 3x3 unsharp-mask sharpness GlEffect executed directly on GPU frames
 * during Media3 Transformer export.
 */
@UnstableApi
class ColorGradeGlEffect(
    private val params: ColorGradeParams
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return ColorGradeShaderProgram(useHdr, params)
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = params.isIdentity()
}

@UnstableApi
private class ColorGradeShaderProgram(
    useHdr: Boolean,
    private val params: ColorGradeParams
) : BaseGlShaderProgram(useHdr, /* inputTexturePoolCapacity= */ 1) {

    private var glProgram: GlProgram? = null
    private var width = 1
    private var height = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        if (glProgram == null) {
            glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER).apply {
                setBufferAttribute(
                    "aFramePosition",
                    GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
                )
            }
        }
        return Size(width, height)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val program = glProgram ?: return
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        program.setFloatsUniform("uTexelSize", floatArrayOf(1f / width.toFloat(), 1f / height.toFloat()))
        program.setFloatUniform("uExposure", params.exposure)
        program.setFloatUniform("uBrightness", params.brightness)
        program.setFloatUniform("uContrast", params.contrast)
        program.setFloatUniform("uHighlights", params.highlights)
        program.setFloatUniform("uShadows", params.shadows)
        program.setFloatUniform("uTemperature", params.temperature)
        program.setFloatUniform("uTint", params.tint)
        program.setFloatUniform("uSaturation", params.saturation)
        program.setFloatUniform("uVibrance", params.vibrance)
        program.setFloatUniform("uGamma", params.gamma.coerceIn(0.4f, 2.5f))
        program.setFloatUniform("uSharpness", params.sharpness.coerceIn(0f, 1f))
        program.setFloatUniform("uSkinProtect", if (params.skinToneProtect) 1f else 0f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        glProgram?.delete()
        glProgram = null
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uExposure;
            uniform float uBrightness;
            uniform float uContrast;
            uniform float uHighlights;
            uniform float uShadows;
            uniform float uTemperature;
            uniform float uTint;
            uniform float uSaturation;
            uniform float uVibrance;
            uniform float uGamma;
            uniform float uSharpness;
            uniform float uSkinProtect;
            varying vec2 vTexSamplingCoord;

            vec3 gradeColor(vec3 c) {
              float evMult = pow(2.0, uExposure * 0.85);
              c = c * evMult + vec3(uBrightness * 0.35);

              float temp = uTemperature * 0.14;
              float tint = uTint * 0.10;
              c.r *= (1.0 + temp + tint * 0.5);
              c.g *= (1.0 - tint);
              c.b *= (1.0 - temp + tint * 0.5);
              c = clamp(c, 0.0, 1.0);

              float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
              float shadowMask = pow(1.0 - luma, 2.0);
              float highlightMask = pow(luma, 2.0);
              float toneShift = uShadows * 0.24 * shadowMask + uHighlights * 0.24 * highlightMask;
              c = clamp(c + vec3(toneShift), 0.0, 1.0);

              c = clamp((c - 0.5) * uContrast + 0.5, 0.0, 1.0);

              float invGamma = 1.0 / max(uGamma, 0.4);
              c = pow(max(c, vec3(0.0)), vec3(invGamma));

              float postLuma = dot(c, vec3(0.2126, 0.7152, 0.0722));
              float maxC = max(c.r, max(c.g, c.b));
              float minC = min(c.r, min(c.g, c.b));
              float sat = (maxC > 0.0001) ? (maxC - minC) / maxC : 0.0;

              float isSkin = 0.0;
              if (uSkinProtect > 0.5 && c.r > c.g && c.g > c.b) {
                float rb = c.r - c.b;
                if (rb > 0.05 && rb < 0.55 && postLuma > 0.14 && postLuma < 0.90) {
                  float rgRatio = (c.r - c.g) / max(rb, 0.0001);
                  if (rgRatio > 0.18 && rgRatio < 0.72) {
                    isSkin = 1.0;
                  }
                }
              }
              float skinDampen = mix(1.0, 0.35, isSkin);
              float vibranceBoost = uVibrance * (1.0 - sat) * 0.65 * skinDampen;
              float effSat = clamp(1.0 + (uSaturation - 1.0) * skinDampen + vibranceBoost, 0.0, 2.2);
              return clamp(mix(vec3(postLuma), c, effSat), 0.0, 1.0);
            }

            void main() {
              vec4 src = texture2D(uTexSampler, vTexSamplingCoord);
              vec3 c = src.rgb;
              if (uSharpness > 0.005) {
                vec3 n = texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexelSize.y)).rgb;
                vec3 s = texture2D(uTexSampler, vTexSamplingCoord - vec2(0.0, uTexelSize.y)).rgb;
                vec3 e = texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexelSize.x, 0.0)).rgb;
                vec3 w = texture2D(uTexSampler, vTexSamplingCoord - vec2(uTexelSize.x, 0.0)).rgb;
                vec3 blur = (n + s + e + w) * 0.25;
                vec3 detail = c - blur;
                // Controlled micro-sharpness avoids haloing on skin/hair edges
                c = clamp(c + clamp(detail, -0.18, 0.18) * (uSharpness * 1.15), 0.0, 1.0);
              }
              gl_FragColor = vec4(gradeColor(c), src.a);
            }
        """
    }
}

/**
 * Burns multiple timed, styled, animated TextOverlayLayer items directly onto exported video frames.
 */
@UnstableApi
class TextLayerBitmapOverlay(
    private val layers: List<TextOverlayLayer>,
    private val outputWidth: Int,
    private val outputHeight: Int
) : BitmapOverlay() {

    private var reusableBitmap: Bitmap? = null
    private val staticSettings: StaticOverlaySettings = StaticOverlaySettings.Builder()
        .setBackgroundFrameAnchor(0f, 0f)
        .setOverlayFrameAnchor(0f, 0f)
        .build()

    override fun getOverlaySettings(presentationTimeUs: Long): StaticOverlaySettings = staticSettings

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val w = outputWidth.coerceIn(64, 3840)
        val h = outputHeight.coerceIn(64, 3840)
        val bmp = reusableBitmap?.takeIf { !it.isRecycled && it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
        bmp.eraseColor(Color.TRANSPARENT)

        val timeMs = (presentationTimeUs / 1000L).coerceAtLeast(0L)
        val canvas = Canvas(bmp)
        renderLayersToCanvas(canvas, w, h, layers, timeMs)
        return bmp
    }

    override fun release() {
        super.release()
        reusableBitmap?.let { if (!it.isRecycled) it.recycle() }
        reusableBitmap = null
    }

    companion object {
        /**
         * Exposed for deterministic Robolectric unit testing of real pixel burn-in.
         */
        fun renderLayersToCanvas(
            canvas: Canvas,
            width: Int,
            height: Int,
            layers: List<TextOverlayLayer>,
            timeMs: Long
        ) {
            val scaleUnit = max(width, height) / 1080f
            for (layer in layers) {
                val (alpha, ySlideFrac) = ColorAndAudioMath.computeTextLayerAnimation(layer, timeMs) ?: continue
                if (alpha <= 0.01f) continue

                val baseTypeface = when (layer.fontStyle) {
                    TextFontStyle.SANS_CLEAN -> Typeface.SANS_SERIF
                    TextFontStyle.SERIF_EDITORIAL -> Typeface.SERIF
                    TextFontStyle.BOLD_DISPLAY -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
                    TextFontStyle.MONO_TECH -> Typeface.MONOSPACE
                }
                val styleFlag = if (layer.isBold) Typeface.BOLD else Typeface.NORMAL
                val textColor = layer.colorArgb.toInt()
                val textAlpha = ((Color.alpha(textColor) * alpha).roundToInt()).coerceIn(0, 255)

                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.create(baseTypeface, styleFlag)
                    textSize = (layer.fontSizeSp * 2.1f * scaleUnit).coerceAtLeast(16f)
                    color = Color.argb(textAlpha, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
                    textAlign = when (layer.alignment) {
                        TextAlignment.LEFT -> Paint.Align.LEFT
                        TextAlignment.CENTER -> Paint.Align.CENTER
                        TextAlignment.RIGHT -> Paint.Align.RIGHT
                    }
                    if (layer.shadowEnabled) {
                        setShadowLayer(
                            6f * scaleUnit,
                            0f,
                            2f * scaleUnit,
                            Color.argb((180 * alpha).roundToInt().coerceIn(0, 255), 0, 0, 0)
                        )
                    }
                }

                val maxLineWidth = width * 0.84f
                val lines = wrapText(layer.text, textPaint, maxLineWidth)
                val fm = textPaint.fontMetrics
                val lineHeight = (fm.descent - fm.ascent) * 1.18f
                val totalHeight = lines.size * lineHeight
                val maxMeasured = lines.maxOfOrNull { textPaint.measureText(it) } ?: 0f

                val anchorX = layer.posX.coerceIn(0.08f, 0.92f) * width
                val anchorY = (layer.posY.coerceIn(0.08f, 0.92f) + ySlideFrac) * height
                val topY = anchorY - totalHeight / 2f

                if (layer.backgroundEnabled) {
                    val padX = 22f * scaleUnit
                    val padY = 12f * scaleUnit
                    val bgColor = layer.backgroundColorArgb.toInt()
                    val bgAlpha = ((Color.alpha(bgColor) * alpha).roundToInt()).coerceIn(0, 255)
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(bgAlpha, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor))
                    }
                    val left = when (layer.alignment) {
                        TextAlignment.LEFT -> anchorX - padX
                        TextAlignment.CENTER -> anchorX - maxMeasured / 2f - padX
                        TextAlignment.RIGHT -> anchorX - maxMeasured - padX
                    }
                    val rect = RectF(left, topY - padY, left + maxMeasured + padX * 2f, topY + totalHeight + padY)
                    canvas.drawRoundRect(rect, 14f * scaleUnit, 14f * scaleUnit, bgPaint)
                }

                var y = topY - fm.ascent
                for (line in lines) {
                    canvas.drawText(line, anchorX, y, textPaint)
                    y += lineHeight
                }
            }
        }

        private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
            val out = mutableListOf<String>()
            for (para in text.split('\n')) {
                val words = para.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (words.isEmpty()) continue
                var cur = ""
                for (w in words) {
                    val next = if (cur.isEmpty()) w else "$cur $w"
                    if (paint.measureText(next) > maxWidth && cur.isNotEmpty()) {
                        out.add(cur)
                        cur = w
                    } else {
                        cur = next
                    }
                }
                if (cur.isNotEmpty()) out.add(cur)
            }
            return out.ifEmpty { listOf(text) }
        }
    }
}

/**
 * Real PCM 16-bit Media3 AudioProcessor executing volume scaling, fade-in/out,
 * 1-pole 80Hz high-pass rumble/hum reduction, peak normalization gain, and soft clipping guard.
 */
@UnstableApi
class RuhiAudioProcessor(
    private val config: AudioEditConfig,
    private val totalDurationMs: Long,
    private val normalizeGain: Float = 1f,
    private val globalStartOffsetMs: Long = 0L
) : BaseAudioProcessor() {

    private var samplesPerChannelProcessed = 0L
    private var sampleRateHz = 48_000
    private var channelCount = 2
    private var hpState: FloatArray? = null
    private var hpPrevIn: FloatArray? = null
    private var tempShorts = ShortArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRateHz = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channelCount = inputAudioFormat.channelCount.coerceAtLeast(1)
        samplesPerChannelProcessed = (globalStartOffsetMs.coerceAtLeast(0L) * sampleRateHz) / 1000L
        hpState = FloatArray(channelCount)
        hpPrevIn = FloatArray(channelCount)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val outBuf = replaceOutputBuffer(remaining)
        outBuf.order(ByteOrder.LITTLE_ENDIAN)

        val shortCount = remaining / 2
        if (tempShorts.size < shortCount) {
            tempShorts = ShortArray(shortCount)
        }
        val inOrder = inputBuffer.order()
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until shortCount) {
            tempShorts[i] = inputBuffer.short
        }
        inputBuffer.order(inOrder)

        val totalFrames = (totalDurationMs.coerceAtLeast(0L) * sampleRateHz) / 1000L
        ColorAndAudioMath.processPcmSamples(
            samples = tempShorts,
            sampleCount = shortCount,
            channels = channelCount,
            sampleRateHz = sampleRateHz,
            startSampleIndex = samplesPerChannelProcessed,
            totalDurationSamples = totalFrames,
            config = config,
            normalizeGain = normalizeGain,
            hpState = hpState,
            hpPrevIn = hpPrevIn
        )
        samplesPerChannelProcessed += (shortCount / channelCount).toLong()

        for (i in 0 until shortCount) {
            outBuf.putShort(tempShorts[i])
        }
        outBuf.flip()
    }

    @Deprecated("Overrides deprecated member in BaseAudioProcessor")
    override fun onFlush() {
        samplesPerChannelProcessed = (globalStartOffsetMs.coerceAtLeast(0L) * sampleRateHz) / 1000L
        hpState?.fill(0f)
        hpPrevIn?.fill(0f)
    }

    override fun onReset() {
        samplesPerChannelProcessed = 0L
        hpState = null
        hpPrevIn = null
        tempShorts = ShortArray(0)
    }
}
