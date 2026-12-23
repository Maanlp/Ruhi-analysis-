package com.example.enhancement

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.example.domain.EnhancementConfig

/**
 * Genuine GPU OpenGL ES 2.0 computational-photography shader performing:
 * 1) Edge-preserving bilateral spatial denoising (suppresses sensor/chroma noise while keeping pores,
 *    hair strands, embroidery, and jewellery edges intact).
 * 2) Variance-gated 8x8 macroblock deblocking smoother for H.264/HEVC compression artifacts.
 * 3) Controlled multi-scale detail/micro-contrast enhancement with warm skin-hue protection
 *    (avoids plastic beauty smoothing and edge haloing).
 */
@UnstableApi
class SpatialDenoiseDetailGlEffect(
    private val config: EnhancementConfig
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return SpatialDenoiseDetailProgram(useHdr, config)
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return (!config.enableSpatialDenoise || config.spatialDenoiseStrength < 0.01f) &&
            (!config.enableDeblocking || config.deblockingStrength < 0.01f) &&
            (!config.enableDetailEnhancement || config.detailStrength < 0.01f)
    }
}

@UnstableApi
private class SpatialDenoiseDetailProgram(
    useHdr: Boolean,
    private val config: EnhancementConfig
) : BaseGlShaderProgram(useHdr, /* inputTexturePoolCapacity= */ 1) {

    private var program: GlProgram? = null
    private var width = 1
    private var height = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        if (program == null) {
            program = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER).apply {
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
        val p = program ?: return
        p.use()
        p.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        p.setFloatsUniform("uTexelSize", floatArrayOf(1f / width.toFloat(), 1f / height.toFloat()))
        p.setFloatUniform("uResolutionW", width.toFloat())
        p.setFloatUniform("uResolutionH", height.toFloat())
        p.setFloatUniform("uDenoise", if (config.enableSpatialDenoise) config.spatialDenoiseStrength.coerceIn(0f, 1f) else 0f)
        p.setFloatUniform("uDeblock", if (config.enableDeblocking) config.deblockingStrength.coerceIn(0f, 1f) else 0f)
        p.setFloatUniform("uDetail", if (config.enableDetailEnhancement) config.detailStrength.coerceIn(0f, 1f) else 0f)
        p.setFloatUniform("uSkinProtect", config.skinProtectionStrength.coerceIn(0f, 1f))
        p.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        program?.delete()
        program = null
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """

        private const val FRAGMENT_SHADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uResolutionW;
            uniform float uResolutionH;
            uniform float uDenoise;
            uniform float uDeblock;
            uniform float uDetail;
            uniform float uSkinProtect;
            varying vec2 vTexCoord;

            float skinMask(vec3 c) {
              float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
              if (c.r > c.g && c.g > c.b && luma > 0.14 && luma < 0.90) {
                float rb = c.r - c.b;
                if (rb > 0.05 && rb < 0.55) {
                  float rg = (c.r - c.g) / max(rb, 0.0001);
                  if (rg > 0.18 && rg < 0.72) return 1.0;
                }
              }
              return 0.0;
            }

            void main() {
              vec4 src = texture2D(uTexSampler, vTexCoord);
              vec3 center = src.rgb;
              float isSkin = skinMask(center);

              // 1. Edge-preserving bilateral spatial denoise (3x3/cross 9-tap kernel)
              vec3 working = center;
              if (uDenoise > 0.01) {
                float sigmaRange = mix(0.03, 0.14, uDenoise) * mix(1.0, 0.65, isSkin * uSkinProtect);
                float invTwoSigma2 = 1.0 / (2.0 * sigmaRange * sigmaRange);
                vec3 sum = center * 1.5;
                float wSum = 1.5;

                vec2 offsets[8];
                offsets[0] = vec2(-1.0, 0.0);
                offsets[1] = vec2( 1.0, 0.0);
                offsets[2] = vec2( 0.0,-1.0);
                offsets[3] = vec2( 0.0, 1.0);
                offsets[4] = vec2(-1.0,-1.0);
                offsets[5] = vec2( 1.0,-1.0);
                offsets[6] = vec2(-1.0, 1.0);
                offsets[7] = vec2( 1.0, 1.0);

                for (int i = 0; i < 8; i++) {
                  vec3 n = texture2D(uTexSampler, vTexCoord + offsets[i] * uTexelSize).rgb;
                  vec3 d = n - center;
                  float dist2 = dot(d, d);
                  float sw = (i < 4) ? 1.0 : 0.65;
                  float rw = exp(-dist2 * invTwoSigma2);
                  float w = sw * rw;
                  sum += n * w;
                  wSum += w;
                }
                vec3 denoised = sum / wSum;
                float blendAmt = uDenoise * mix(0.85, 0.45, isSkin * uSkinProtect);
                working = mix(center, denoised, blendAmt);
              }

              // 2. Variance-gated 8x8 macroblock boundary deblocking
              if (uDeblock > 0.01) {
                vec2 px = vTexCoord * vec2(uResolutionW, uResolutionH);
                float mx = mod(px.x, 8.0);
                float my = mod(px.y, 8.0);
                float nearBoundary = ((mx < 1.2 || mx > 6.8) || (my < 1.2 || my > 6.8)) ? 1.0 : 0.0;
                if (nearBoundary > 0.5) {
                  vec3 l = texture2D(uTexSampler, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb;
                  vec3 r = texture2D(uTexSampler, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb;
                  vec3 u = texture2D(uTexSampler, vTexCoord - vec2(0.0, uTexelSize.y)).rgb;
                  vec3 dn = texture2D(uTexSampler, vTexCoord + vec2(0.0, uTexelSize.y)).rgb;
                  vec3 avg4 = (l + r + u + dn) * 0.25;
                  float diffMag = length(working - avg4);
                  // Smooth only subtle-to-moderate block seams (< 0.14), preserve crisp real edges
                  if (diffMag < 0.14) {
                    working = mix(working, avg4, uDeblock * 0.55);
                  }
                }
              }

              // 3. Multi-scale skin-protected micro-detail enhancement (cored against flat-area noise & clamped against halos)
              if (uDetail > 0.01) {
                vec3 n1 = texture2D(uTexSampler, vTexCoord + vec2(0.0, uTexelSize.y)).rgb;
                vec3 s1 = texture2D(uTexSampler, vTexCoord - vec2(0.0, uTexelSize.y)).rgb;
                vec3 e1 = texture2D(uTexSampler, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb;
                vec3 w1 = texture2D(uTexSampler, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb;
                vec3 blurFine = (n1 + s1 + e1 + w1) * 0.25;
                vec3 detail = working - blurFine;
                // Coring dead-zone prevents amplifying subtle sensor grain in flat shadows/skies
                float edgeWeight = smoothstep(0.012, 0.045, length(detail));
                // Stronger detail on hair/fabric/jewellery; gentler on skin to preserve natural pores
                float safeAmt = uDetail * edgeWeight * mix(1.05, 0.35, isSkin * uSkinProtect);
                working = clamp(working + clamp(detail, -0.14, 0.14) * safeAmt, 0.0, 1.0);
              }

              gl_FragColor = vec4(working, src.a);
            }
        """
    }
}

/**
 * Genuine GPU motion-gated temporal denoiser using a ping-pong pair of offscreen OpenGL ES FBOs.
 * Reads from the previous-frame texture while writing to a separate texture to avoid GLES 2.0
 * feedback loops, and disables blending on moving pixels (hands, blinking, hair, pans, cuts).
 */
@UnstableApi
class TemporalDenoiseGlEffect(
    private val strength: Float
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return TemporalDenoiseProgram(useHdr, strength.coerceIn(0f, 1f))
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = strength < 0.02f
}

@UnstableApi
private class TemporalDenoiseProgram(
    useHdr: Boolean,
    private val strength: Float
) : BaseGlShaderProgram(useHdr, /* inputTexturePoolCapacity= */ 1) {

    private var blendProgram: GlProgram? = null
    private val prevTexIds = intArrayOf(-1, -1)
    private val prevFboIds = intArrayOf(-1, -1)
    private var readIdx = 0
    private var hasPrevFrame = false
    private var buffersReady = false
    private var width = 1
    private var height = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth.coerceAtLeast(1)
        height = inputHeight.coerceAtLeast(1)
        hasPrevFrame = false
        readIdx = 0
        if (blendProgram == null) {
            blendProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER).apply {
                setBufferAttribute(
                    "aFramePosition",
                    GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
                )
            }
        }
        allocatePingPongBuffers(width, height)
        return Size(width, height)
    }

    private fun allocatePingPongBuffers(w: Int, h: Int) {
        releasePrevBuffer()
        val prevFbo = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)

        GLES20.glGenTextures(2, prevTexIds, 0)
        GLES20.glGenFramebuffers(2, prevFboIds, 0)

        var allComplete = true
        for (i in 0 until 2) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTexIds[i])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFboIds[i])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, prevTexIds[i], 0)
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                allComplete = false
            }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        if (!allComplete) {
            releasePrevBuffer()
        } else {
            buffersReady = true
        }
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val p = blendProgram ?: return
        val curFbo = IntArray(1)
        val curViewport = IntArray(4)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, curFbo, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, curViewport, 0)

        val readTexId = if (buffersReady && hasPrevFrame) prevTexIds[readIdx] else inputTexId
        val activeStrength = if (buffersReady && hasPrevFrame) strength * 0.65f else 0f

        // Pass 1: Draw blended frame to Media3's output FBO (reading only from readTexId + inputTexId)
        p.use()
        p.setSamplerTexIdUniform("uCurTex", inputTexId, 0)
        p.setSamplerTexIdUniform("uPrevTex", readTexId, 1)
        p.setFloatUniform("uStrength", activeStrength)
        p.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // Pass 2: Write updated history into the opposite ping-pong FBO (never samples the write target)
        if (buffersReady) {
            val writeIdx = 1 - readIdx
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFboIds[writeIdx])
            GLES20.glViewport(0, 0, width, height)
            p.use()
            p.setSamplerTexIdUniform("uCurTex", inputTexId, 0)
            p.setSamplerTexIdUniform("uPrevTex", readTexId, 1)
            p.setFloatUniform("uStrength", if (hasPrevFrame) strength * 0.55f else 0f)
            p.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, curFbo[0])
            GLES20.glViewport(curViewport[0], curViewport[1], curViewport[2], curViewport[3])
            readIdx = writeIdx
            hasPrevFrame = true
        }
    }

    private fun releasePrevBuffer() {
        for (i in 0 until 2) {
            if (prevFboIds[i] != -1) {
                GLES20.glDeleteFramebuffers(1, intArrayOf(prevFboIds[i]), 0)
                prevFboIds[i] = -1
            }
            if (prevTexIds[i] != -1) {
                GLES20.glDeleteTextures(1, intArrayOf(prevTexIds[i]), 0)
                prevTexIds[i] = -1
            }
        }
        readIdx = 0
        hasPrevFrame = false
        buffersReady = false
    }

    override fun release() {
        super.release()
        releasePrevBuffer()
        blendProgram?.delete()
        blendProgram = null
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uCurTex;
            uniform sampler2D uPrevTex;
            uniform float uStrength;
            varying vec2 vTexCoord;

            void main() {
              vec4 cur = texture2D(uCurTex, vTexCoord);
              vec4 prev = texture2D(uPrevTex, vTexCoord);
              float delta = length(cur.rgb - prev.rgb);
              // Strict motion gate: zero blend when pixel moves noticeably (prevents ghosting/doubles)
              float motionGate = 1.0 - smoothstep(0.025, 0.11, delta);
              float w = clamp(uStrength * motionGate, 0.0, 0.65);
              gl_FragColor = vec4(mix(cur.rgb, prev.rgb, w), cur.a);
            }
        """
    }
}
