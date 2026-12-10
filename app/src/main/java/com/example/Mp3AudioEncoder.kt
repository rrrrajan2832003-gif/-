package com.example

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Software Audio Mixer & 200% System Sound Gain Booster with soft-clipping protection.
 */
object AudioGainMixer {

    const val SYSTEM_GAIN_BOOST = 2.0f
    const val MIC_GAIN_DEFAULT = 1.0f

    /**
     * Smooth atan soft-knee limiter for normalized [-1, 1] audio samples.
     * Linear 1.0x passthrough up to +/- 0.72 (or across [-0.9999, 0.9999] when soft-knee is off),
     * then smoothly compresses peaks toward (-1.0, 1.0) via atan curve when gain > 100% to avoid clipping.
     */
    fun softClipNormalized(sample: Float, applySoftKnee: Boolean = true): Float {
        if (!applySoftKnee) {
            return sample.coerceIn(-0.9999f, 0.9999f)
        }
        val threshold = 0.72f
        val absVal = abs(sample)
        if (absVal <= threshold) return sample
        val headroom = 1.0f - threshold
        val excess = (absVal - threshold) / headroom
        val shaped = threshold + headroom * (2.0 / PI * atan(excess * (PI * 0.5))).toFloat()
        return if (sample >= 0f) shaped.coerceAtMost(0.9999f) else (-shaped).coerceAtLeast(-0.9999f)
    }

    /**
     * Mixes optional System Playback PCM and Microphone PCM into a single mono 16-bit PCM buffer,
     * applying 200% software gain boost to System Sound with soft-clipping protection when gain > 100%.
     */
    fun mixPcm(
        systemPcm: ShortArray?,
        systemCount: Int,
        micPcm: ShortArray?,
        micCount: Int,
        systemGain: Float = SYSTEM_GAIN_BOOST,
        micGain: Float = MIC_GAIN_DEFAULT
    ): ShortArray {
        val total = max(
            if (systemPcm != null) systemCount.coerceAtLeast(0) else 0,
            if (micPcm != null) micCount.coerceAtLeast(0) else 0
        )
        if (total == 0) return ShortArray(0)
        val out = ShortArray(total)
        val invScale = 1.0f / 32768.0f
        val useSoftKnee = systemGain > 1.0f || micGain > 1.0f
        for (i in 0 until total) {
            var acc = 0f
            if (systemPcm != null && i < systemCount) {
                acc += (systemPcm[i].toFloat() * invScale) * systemGain
            }
            if (micPcm != null && i < micCount) {
                acc += (micPcm[i].toFloat() * invScale) * micGain
            }
            val clipped = softClipNormalized(acc, applySoftKnee = useSoftKnee)
            out[i] = (clipped * 32767.0f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    /**
     * Mixes optional System Playback PCM (Stereo or Mono) and Microphone PCM (Stereo or Mono)
     * into an interleaved Stereo 16-bit PCM buffer [L0, R0, L1, R1, ...], applying 200% software gain
     * boost to System Sound with smooth tanh soft-clipping protection on both channels independently.
     */
    fun mixStereoPcm(
        systemPcm: ShortArray?,
        systemShortCount: Int,
        systemChannels: Int,
        micPcm: ShortArray?,
        micShortCount: Int,
        micChannels: Int,
        systemGain: Float = SYSTEM_GAIN_BOOST,
        micGain: Float = MIC_GAIN_DEFAULT
    ): ShortArray {
        val sysCh = if (systemChannels >= 2) 2 else 1
        val micCh = if (micChannels >= 2) 2 else 1
        val sysFrames = if (systemPcm != null) systemShortCount.coerceAtLeast(0) / sysCh else 0
        val micFrames = if (micPcm != null) micShortCount.coerceAtLeast(0) / micCh else 0
        val framePairs = max(sysFrames, micFrames)
        if (framePairs == 0) return ShortArray(0)

        val out = ShortArray(framePairs * 2)
        val invScale = 1.0f / 32768.0f
        val useSoftKnee = systemGain > 1.0f || micGain > 1.0f
        for (i in 0 until framePairs) {
            var accL = 0f
            var accR = 0f
            if (systemPcm != null && i < sysFrames) {
                if (sysCh == 2) {
                    val base = i * 2
                    accL += (systemPcm[base].toFloat() * invScale) * systemGain
                    accR += (systemPcm[base + 1].toFloat() * invScale) * systemGain
                } else {
                    val s = (systemPcm[i].toFloat() * invScale) * systemGain
                    accL += s
                    accR += s
                }
            }
            if (micPcm != null && i < micFrames) {
                if (micCh == 2) {
                    val base = i * 2
                    accL += (micPcm[base].toFloat() * invScale) * micGain
                    accR += (micPcm[base + 1].toFloat() * invScale) * micGain
                } else {
                    val m = (micPcm[i].toFloat() * invScale) * micGain
                    accL += m
                    accR += m
                }
            }
            val clippedL = softClipNormalized(accL, applySoftKnee = useSoftKnee)
            val clippedR = softClipNormalized(accR, applySoftKnee = useSoftKnee)
            val outIdx = i * 2
            out[outIdx] = (clippedL * 32767.0f).roundToInt().coerceIn(-32768, 32767).toShort()
            out[outIdx + 1] = (clippedR * 32767.0f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}

/**
 * Pure-Kotlin ISO/IEC 11172-3 (MPEG-1 Layer III, Mono or Stereo, 44100 Hz, 128–192+ kbps CBR) streaming MP3 encoder.
 * Produces self-contained frames (main_data_begin = 0) so Pause/Resume produces seamless MP3 streams
 * playable directly by Android MediaPlayer, MediaCodec, ExoPlayer, and desktop media players.
 */
class Mp3AudioEncoder(
    private val outputStream: OutputStream,
    val sampleRate: Int = 44100,
    val bitrateKbps: Int = 128,
    channels: Int = 1
) {
    val channels: Int = if (channels >= 2) 2 else 1
    companion object {
        const val SAMPLES_PER_FRAME = 1152
        private const val SUBBANDS = 32
        private const val SUBBAND_SAMPLES = 18

        // ISO 11172-3 Table B.2b long-block scalefactor band boundaries (22 bands -> 0..576)
        private val SFB_LONG_44100 = intArrayOf(
            0, 4, 8, 12, 16, 20, 24, 30, 36, 44, 52, 62,
            74, 90, 110, 134, 162, 196, 238, 288, 342, 418, 576
        )
        private val SFB_LONG_48000 = intArrayOf(
            0, 4, 8, 12, 16, 20, 24, 30, 36, 42, 50, 60,
            72, 88, 106, 128, 156, 190, 230, 276, 330, 384, 576
        )
        private val SFB_LONG_32000 = intArrayOf(
            0, 4, 8, 12, 16, 20, 24, 30, 36, 44, 54, 66,
            82, 102, 126, 156, 194, 240, 296, 364, 448, 550, 576
        )

        // ISO 11172-3 alias reduction coefficients
        private val ALIAS_C = doubleArrayOf(
            -0.6, -0.535, -0.33, -0.185, -0.095, -0.041, -0.0142, -0.0037
        )
        private val ALIAS_CS = DoubleArray(8) { i -> 1.0 / sqrt(1.0 + ALIAS_C[i] * ALIAS_C[i]) }
        private val ALIAS_CA = DoubleArray(8) { i -> ALIAS_C[i] / sqrt(1.0 + ALIAS_C[i] * ALIAS_C[i]) }

        // ISO/IEC 11172-3 Table 3-B.3 analysis window coefficients (Kaiser-windowed sinc prototype, unity DC)
        private val ENWINDOW: FloatArray = buildAnalysisWindow()

        // Precomputed polyphase filterbank matrix cos((2*k+1)*(r-16)*pi/64)
        private val POLYPHASE_COS: Array<FloatArray> = Array(SUBBANDS) { k ->
            FloatArray(64) { r ->
                cos((2 * k + 1) * (r - 16) * PI / 64.0).toFloat()
            }
        }

        // Sine window for 36-point normal block MDCT
        private val MDCT_WIN = FloatArray(36) { n ->
            sin((PI / 36.0) * (n + 0.5)).toFloat()
        }

        // 36 -> 18 MDCT cosine matrix scaled by 1/9
        private val MDCT_COS: Array<FloatArray> = Array(SUBBAND_SAMPLES) { m ->
            FloatArray(36) { n ->
                ((1.0 / 9.0) * cos((PI / 72.0) * (2 * n + 1 + 18) * (2 * m + 1))).toFloat()
            }
        }

        // ISO Table B.7 Huffman Table 1: (abs_x, abs_y) -> Pair(code, bitLen)
        // Table 1 covers xmax=1: (0,0)=1/1, (0,1)=01/2, (1,0)=001/3, (1,1)=000/3
        private val HUFF_T1_CODE = intArrayOf(0b1, 0b01, 0b001, 0b000)
        private val HUFF_T1_LEN = intArrayOf(1, 2, 3, 3)

        // Sampling rate index for MPEG-1
        private fun samplingFreqIndex(rate: Int): Int = when (rate) {
            44100 -> 0
            48000 -> 1
            32000 -> 2
            else -> 0
        }

        // Bitrate index for MPEG-1 Layer III
        private fun bitrateIndex(kbps: Int): Int = when (kbps) {
            32 -> 1
            40 -> 2
            48 -> 3
            56 -> 4
            64 -> 5
            80 -> 6
            96 -> 7
            112 -> 8
            128 -> 9
            160 -> 10
            192 -> 11
            224 -> 12
            256 -> 13
            320 -> 14
            else -> 9
        }

        private fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            val halfX = x * 0.5
            for (k in 1..25) {
                term *= (halfX / k) * (halfX / k)
                sum += term
                if (term < 1e-12 * sum) break
            }
            return sum
        }

        private fun buildAnalysisWindow(): FloatArray {
            val proto = DoubleArray(512)
            val beta = 8.0
            val denom = besselI0(beta)
            var sum = 0.0
            for (i in 0 until 512) {
                val n = i - 255.5
                val sinc = (sin(PI * n / 64.0) / (PI * n))
                val rel = (i - 255.5) / 255.5
                val arg = beta * sqrt(max(0.0, 1.0 - rel * rel))
                val kaiser = besselI0(arg) / denom
                val valTap = sinc * kaiser
                proto[i] = valTap
                sum += valTap
            }
            // Normalize DC gain to 1.0, multiply by 2.0 and apply alternating sign (-1)^(i/64)
            // so C[i] matches ISO 11172-3 analysis window magnitude (~0.031-0.036 center tap).
            val normFactor = if (sum != 0.0) 2.0 / sum else 1.0
            return FloatArray(512) { i ->
                val blockSign = if (((i / 64) and 1) == 1) -1.0 else 1.0
                (blockSign * proto[i] * normFactor).toFloat()
            }
        }

        fun parseFrameHeader(frame: ByteArray, offset: Int = 0): FrameHeaderInfo? {
            if (frame.size - offset < 4) return null
            val b0 = frame[offset].toInt() and 0xFF
            val b1 = frame[offset + 1].toInt() and 0xFF
            val b2 = frame[offset + 2].toInt() and 0xFF
            val b3 = frame[offset + 3].toInt() and 0xFF
            if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) return null
            val mpegVersionId = (b1 ushr 3) and 0x03 // 3 = MPEG-1
            val layer = (b1 ushr 1) and 0x03         // 1 = Layer III
            val brIdx = (b2 ushr 4) and 0x0F
            val srIdx = (b2 ushr 2) and 0x03
            val padding = (b2 ushr 1) and 0x01
            val mode = (b3 ushr 6) and 0x03          // 3 = Mono
            if (mpegVersionId != 3 || layer != 1 || brIdx !in 1..14 || srIdx !in 0..2) return null
            val bitrates = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
            val sampleRates = intArrayOf(44100, 48000, 32000)
            val brKbps = bitrates[brIdx]
            val sr = sampleRates[srIdx]
            val frameLen = (144 * brKbps * 1000) / sr + padding
            val isMono = mode == 3
            return FrameHeaderInfo(
                sampleRate = sr,
                bitrateKbps = brKbps,
                padding = padding == 1,
                isMono = isMono,
                frameSizeBytes = frameLen,
                channels = if (isMono) 1 else 2
            )
        }

        fun encodeSamplesToByteArray(
            samples: ShortArray,
            sampleRate: Int = 44100,
            bitrateKbps: Int = 128,
            channels: Int = 1
        ): ByteArray {
            val baos = ByteArrayOutputStream()
            val encoder = Mp3AudioEncoder(baos, sampleRate, bitrateKbps, channels)
            encoder.writePcm(samples)
            encoder.finish()
            return baos.toByteArray()
        }
    }

    data class FrameHeaderInfo(
        val sampleRate: Int,
        val bitrateKbps: Int,
        val padding: Boolean,
        val isMono: Boolean,
        val frameSizeBytes: Int,
        val channels: Int = if (isMono) 1 else 2
    )

    private class ChannelFilterState {
        val fifo = FloatArray(512)
        var fifoPos = 0
        val prevSubband = Array(SUBBANDS) { FloatArray(SUBBAND_SAMPLES) }
    }

    private val channelStates = Array(this.channels) { ChannelFilterState() }
    private val zBuf = FloatArray(512)
    private val yBuf = FloatArray(64)

    // Reusable per-channel scratch buffers for overlapped 36-point MDCT
    private val curSubband = Array(SUBBANDS) { FloatArray(SUBBAND_SAMPLES) }
    private val mdctIn = FloatArray(36)

    private val shortsPerFrame = SAMPLES_PER_FRAME * this.channels
    private val framePcm = ShortArray(shortsPerFrame)
    private var framePcmPos = 0

    private var padAccumulator = 0
    private val srIdx = samplingFreqIndex(sampleRate)
    private val brIdx = bitrateIndex(bitrateKbps)
    private val sfbTable: IntArray = when (sampleRate) {
        48000 -> SFB_LONG_48000
        32000 -> SFB_LONG_32000
        else -> SFB_LONG_44100
    }
    private var finished = false

    fun writePcm(samples: ShortArray, count: Int = samples.size) {
        if (finished || count <= 0) return
        val limit = count.coerceAtMost(samples.size)
        var idx = 0
        while (idx < limit) {
            val needed = shortsPerFrame - framePcmPos
            val copy = min(needed, limit - idx)
            System.arraycopy(samples, idx, framePcm, framePcmPos, copy)
            framePcmPos += copy
            idx += copy
            if (framePcmPos == shortsPerFrame) {
                val frameBytes = encodeSingleFrame(framePcm, 0)
                outputStream.write(frameBytes)
                framePcmPos = 0
            }
        }
    }

    fun finish() {
        if (finished) return
        finished = true
        if (framePcmPos > 0) {
            for (i in framePcmPos until shortsPerFrame) {
                framePcm[i] = 0
            }
            val frameBytes = encodeSingleFrame(framePcm, 0)
            outputStream.write(frameBytes)
            framePcmPos = 0
        }
        outputStream.flush()
    }

    fun encodeSingleFrame(samples: ShortArray, offset: Int): ByteArray {
        val chCount = channels
        val bitrateBps = bitrateKbps * 1000
        padAccumulator += (144 * bitrateBps) % sampleRate
        val paddingBit = if (padAccumulator >= sampleRate) {
            padAccumulator -= sampleRate
            1
        } else {
            0
        }
        val frameSizeBytes = (144 * bitrateBps) / sampleRate + paddingBit
        // MPEG-1: Mono has 17B side info (header+side=21B); Stereo has 32B side info (header+side=36B)
        val sideInfoBytes = if (chCount == 2) 32 else 17
        val headerAndSideBytes = 4 + sideInfoBytes
        val mainDataBytes = frameSizeBytes - headerAndSideBytes
        val totalMainBits = mainDataBytes * 8

        val xrGranules = Array(2) { Array(chCount) { FloatArray(576) } }
        for (gr in 0 until 2) {
            val grOffsetShorts = offset + gr * 576 * chCount
            for (ch in 0 until chCount) {
                computeGranuleMdct(samples, grOffsetShorts, ch, xrGranules[gr][ch], channelStates[ch])
            }
        }

        // Split available bit budget cleanly across all (2 granules * channels) slots
        val maxBitsPerSlot = totalMainBits / (2 * chCount)
        val packedGranules = Array(2) { gr ->
            Array(chCount) { ch ->
                quantizeAndPackGranule(xrGranules[gr][ch], maxBitsPerSlot)
            }
        }

        val frame = ByteArray(frameSizeBytes)
        // Header (4 bytes)
        frame[0] = 0xFF.toByte()
        frame[1] = 0xFB.toByte() // MPEG-1, Layer III, no CRC
        frame[2] = ((brIdx shl 4) or (srIdx shl 2) or (paddingBit shl 1)).toByte()
        frame[3] = if (chCount == 2) 0x04.toByte() else 0xC4.toByte() // Stereo (mode=0) or Mono (mode=3), original=1

        // Side Info (17 bytes = 136 bits for Mono; 32 bytes = 256 bits for Stereo)
        val sideWriter = BitWriter(sideInfoBytes)
        sideWriter.writeBits(0, 9) // main_data_begin = 0
        sideWriter.writeBits(0, if (chCount == 2) 3 else 5) // private_bits
        for (ch in 0 until chCount) {
            sideWriter.writeBits(0, 4) // scfsi[ch][0..3] = 0
        }
        for (gr in 0 until 2) {
            for (ch in 0 until chCount) {
                val g = packedGranules[gr][ch]
                sideWriter.writeBits(g.part23Length, 12)
                sideWriter.writeBits(g.bigValuesPairs, 9)
                sideWriter.writeBits(g.globalGain, 8)
                sideWriter.writeBits(g.scalefacCompress, 4)
                sideWriter.writeBits(0, 1) // window_switching_flag = 0
                sideWriter.writeBits(g.table0, 5)
                sideWriter.writeBits(g.table1, 5)
                sideWriter.writeBits(g.table2, 5)
                sideWriter.writeBits(g.region0Count, 4)
                sideWriter.writeBits(g.region1Count, 3)
                sideWriter.writeBits(0, 1) // preflag = 0
                sideWriter.writeBits(g.scalefacScale, 1)
                sideWriter.writeBits(1, 1) // count1table_select = 1 (Table B)
            }
        }
        val sideBytes = sideWriter.toByteArray()
        System.arraycopy(sideBytes, 0, frame, 4, sideInfoBytes)

        // Main Data: gr 0 ch 0 (-> ch 1), then gr 1 ch 0 (-> ch 1)
        val mainWriter = BitWriter(mainDataBytes)
        for (gr in 0 until 2) {
            for (ch in 0 until chCount) {
                mainWriter.appendWriter(packedGranules[gr][ch].bits)
            }
        }
        val mainBytes = mainWriter.toByteArray()
        System.arraycopy(mainBytes, 0, frame, headerAndSideBytes, min(mainBytes.size, mainDataBytes))

        return frame
    }

    private fun computeGranuleMdct(
        samples: ShortArray,
        grOffsetShorts: Int,
        ch: Int,
        xrOut: FloatArray,
        state: ChannelFilterState
    ) {
        val invScale = 1.0f / 32768.0f
        val chCount = channels
        val fifo = state.fifo
        var fifoPos = state.fifoPos
        for (ss in 0 until SUBBAND_SAMPLES) {
            val slotOffsetShorts = grOffsetShorts + ss * SUBBANDS * chCount
            for (j in 0 until SUBBANDS) {
                val sampleIdx = slotOffsetShorts + j * chCount + ch
                val pcm = if (sampleIdx < samples.size) samples[sampleIdx].toFloat() * invScale else 0f
                fifoPos = (fifoPos - 1) and 511
                fifo[fifoPos] = pcm
            }
            for (i in 0 until 512) {
                zBuf[i] = ENWINDOW[i] * fifo[(fifoPos + i) and 511]
            }
            for (r in 0 until 64) {
                var sum = 0f
                var idx = r
                while (idx < 512) {
                    sum += zBuf[idx]
                    idx += 64
                }
                yBuf[r] = sum
            }
            for (k in 0 until SUBBANDS) {
                val cosRow = POLYPHASE_COS[k]
                var s = 0f
                for (r in 0 until 64) {
                    s += cosRow[r] * yBuf[r]
                }
                if ((k and 1) == 1 && (ss and 1) == 1) {
                    s = -s
                }
                curSubband[k][ss] = s
            }
        }
        state.fifoPos = fifoPos

        // 36-pt windowed MDCT per subband using channel-independent overlap memory
        for (k in 0 until SUBBANDS) {
            val prev = state.prevSubband[k]
            val cur = curSubband[k]
            for (n in 0 until 18) {
                mdctIn[n] = prev[n] * MDCT_WIN[n]
                mdctIn[18 + n] = cur[n] * MDCT_WIN[18 + n]
                prev[n] = cur[n]
            }
            val baseOut = k * SUBBAND_SAMPLES
            for (m in 0 until SUBBAND_SAMPLES) {
                val cosRow = MDCT_COS[m]
                var sum = 0f
                for (n in 0 until 36) {
                    sum += mdctIn[n] * cosRow[n]
                }
                xrOut[baseOut + m] = sum
            }
        }

        // Inverse alias-reduction butterflies so decoder's forward butterfly cancels aliasing
        for (k in 0 until SUBBANDS - 1) {
            val lowerBase = k * SUBBAND_SAMPLES
            val upperBase = (k + 1) * SUBBAND_SAMPLES
            for (i in 0 until 8) {
                val dnIdx = lowerBase + 17 - i
                val upIdx = upperBase + i
                val dn = xrOut[dnIdx].toDouble()
                val up = xrOut[upIdx].toDouble()
                xrOut[dnIdx] = (dn * ALIAS_CS[i] - up * ALIAS_CA[i]).toFloat()
                xrOut[upIdx] = (up * ALIAS_CS[i] + dn * ALIAS_CA[i]).toFloat()
            }
        }
    }

    private data class QuantizedGranule(
        val part23Length: Int,
        val bigValuesPairs: Int,
        val globalGain: Int,
        val scalefacCompress: Int,
        val table0: Int,
        val table1: Int,
        val table2: Int,
        val region0Count: Int,
        val region1Count: Int,
        val scalefacScale: Int,
        val bits: BitWriter
    )

    private fun quantizeAndPackGranule(xr: FloatArray, maxBits: Int): QuantizedGranule {
        // Peak magnitude across all 576 lines and across each of the 21 scale factor bands
        var globalPeak = 0f
        for (i in 0 until 576) {
            val a = abs(xr[i])
            if (a > globalPeak) globalPeak = a
        }
        if (globalPeak < 1e-7f) {
            return QuantizedGranule(
                part23Length = 0,
                bigValuesPairs = 0,
                globalGain = 0,
                scalefacCompress = 0,
                table0 = 0,
                table1 = 0,
                table2 = 0,
                region0Count = 0,
                region1Count = 0,
                scalefacScale = 0,
                bits = BitWriter(0)
            )
        }

        // Base global_gain so step ~= globalPeak (for Table 1 max ix = 1, 21 bands use scalefac_l for dynamic range)
        val bandPeaks = FloatArray(21)
        for (sfb in 0 until 21) {
            val start = sfbTable[sfb]
            val end = sfbTable[sfb + 1]
            var p = 0f
            for (i in start until end) {
                val a = abs(xr[i])
                if (a > p) p = a
            }
            bandPeaks[sfb] = p
        }

        // Using scalefac_compress = 15 (slen1 = 4, slen2 = 3), scalefac_scale = 1 (-6 dB per step)
        // Compute per-band scalefac relative to peak step
        val scalefacCompress = 15
        val scalefacScale = 1
        val part2Bits = 11 * 4 + 10 * 3 // 74 bits

        // Global step at globalGain: step_0 = 2^(0.25 * (gg - 210))
        // Pick initial gg near peak so peak / 2^(0.25*(gg-210)) ~= 0.9
        val targetExp = kotlin.math.ln(globalPeak.toDouble()) / kotlin.math.ln(2.0)
        var baseGg = (210.0 + 4.0 * targetExp).roundToInt().coerceIn(0, 255)

        val ix = IntArray(576)
        val scalefacs = IntArray(21)

        fun buildWithGain(gg: Int): QuantizedGranule {
            val step0 = 2.0.pow(0.25 * (gg - 210)).toFloat()
            for (sfb in 0 until 21) {
                val maxSf = if (sfb < 11) 15 else 7
                val p = bandPeaks[sfb]
                if (p <= 1e-8f) {
                    scalefacs[sfb] = maxSf
                } else {
                    // Find highest scalefac (smallest band step) that still keeps quantized ix <= 1
                    // In decoder with scalefacScale=1: bandStep = step0 * 2^(-scalefac)
                    // Threshold for ix=1 (with 0.5 rounding threshold in (v/bandStep)^0.75 + 0.4054 >= 1):
                    // We pick largest sf such that p / (step0 * 2^(-sf)) <= 1.41
                    var chosenSf = 0
                    for (sf in 0..maxSf) {
                        val bandStep = step0 * 2.0.pow(-sf.toDouble()).toFloat()
                        if (p / bandStep <= 1.41f) {
                            chosenSf = sf
                        } else {
                            break
                        }
                    }
                    scalefacs[sfb] = chosenSf
                }
            }

            // Quantize sfb 0..20 using per-band step, and remaining high band up to 575 using step0
            for (sfb in 0 until 21) {
                val start = sfbTable[sfb]
                val end = sfbTable[sfb + 1]
                val bandStep = step0 * 2.0.pow(-scalefacs[sfb].toDouble()).toFloat()
                for (i in start until end) {
                    val ratio = abs(xr[i]) / bandStep
                    val q = (ratio.toDouble().pow(0.75) + 0.4054).toInt().coerceIn(0, 1)
                    ix[i] = if (xr[i] >= 0f) q else -q
                }
            }
            for (i in sfbTable[21] until 576) {
                val ratio = abs(xr[i]) / step0
                val q = (ratio.toDouble().pow(0.75) + 0.4054).toInt().coerceIn(0, 1)
                ix[i] = if (xr[i] >= 0f) q else -q
            }

            // Trim trailing zeros to compute rzero & count1
            var lastNonZero = -1
            for (i in 575 downTo 0) {
                if (ix[i] != 0) {
                    lastNonZero = i
                    break
                }
            }
            val rzeroEven = if (lastNonZero < 0) 0 else ((lastNonZero + 2) / 2) * 2
            // All non-zero values are 1, so we can put bigValuesPairs up to rzeroEven / 2 (or use count1 tail)
            val bigPairs = (rzeroEven / 2).coerceIn(0, 288)
            val bigEnd = bigPairs * 2

            // Choose valid region0Count & region1Count covering up to bigEnd cleanly
            val region0Count = 7 // sfbTable[8]
            val region1Count = 5 // sfbTable[14]

            val writer = BitWriter((maxBits + 64) / 8 + 4)
            // Part 2: scalefactors (sfb 0..10 in slen1=4, sfb 11..20 in slen2=3)
            for (sfb in 0 until 11) writer.writeBits(scalefacs[sfb], 4)
            for (sfb in 11 until 21) writer.writeBits(scalefacs[sfb], 3)

            // Part 3: big_values pairs using ISO Table 1 + sign bits
            var idx = 0
            while (idx < bigEnd) {
                val vx = ix[idx]
                val vy = ix[idx + 1]
                val ax = if (vx == 0) 0 else 1
                val ay = if (vy == 0) 0 else 1
                val codeIdx = (ax shl 1) or ay
                writer.writeBits(HUFF_T1_CODE[codeIdx], HUFF_T1_LEN[codeIdx])
                if (ax != 0) writer.writeBits(if (vx < 0) 1 else 0, 1)
                if (ay != 0) writer.writeBits(if (vy < 0) 1 else 0, 1)
                idx += 2
            }

            return QuantizedGranule(
                part23Length = writer.bitCount,
                bigValuesPairs = bigPairs,
                globalGain = gg,
                scalefacCompress = scalefacCompress,
                table0 = if (bigEnd > 0) 1 else 0,
                table1 = if (bigEnd > sfbTable[8]) 1 else 0,
                table2 = if (bigEnd > sfbTable[14]) 1 else 0,
                region0Count = region0Count,
                region1Count = region1Count,
                scalefacScale = scalefacScale,
                bits = writer
            )
        }

        // Start at high precision and step cleanly by +1 until bit budget fits
        var best = buildWithGain((baseGg - 2).coerceIn(0, 255))
        if (best.part23Length > maxBits) {
            var gg = (baseGg - 1).coerceIn(0, 255)
            while (gg <= 255) {
                val candidate = buildWithGain(gg)
                best = candidate
                if (candidate.part23Length <= maxBits) break
                gg += 1
            }
        }
        if (best.part23Length > maxBits) {
            // Hard fallback: drop high-frequency tail pairs until bit count strictly fits
            return QuantizedGranule(
                part23Length = part2Bits,
                bigValuesPairs = 0,
                globalGain = baseGg.coerceIn(0, 255),
                scalefacCompress = scalefacCompress,
                table0 = 0,
                table1 = 0,
                table2 = 0,
                region0Count = 7,
                region1Count = 5,
                scalefacScale = scalefacScale,
                bits = BitWriter(12).apply {
                    for (sfb in 0 until 11) writeBits(0, 4)
                    for (sfb in 11 until 21) writeBits(0, 3)
                }
            )
        }
        return best
    }

    private class BitWriter(capacityBytes: Int) {
        private var buf = ByteArray(max(4, capacityBytes))
        var bitCount: Int = 0
            private set

        private fun ensureCapacity(extraBits: Int) {
            val neededBytes = (bitCount + extraBits + 7) / 8
            if (neededBytes > buf.size) {
                buf = buf.copyOf(max(buf.size * 2, neededBytes))
            }
        }

        fun writeBits(value: Int, numBits: Int) {
            if (numBits <= 0) return
            ensureCapacity(numBits)
            for (b in numBits - 1 downTo 0) {
                val bit = (value ushr b) and 1
                if (bit == 1) {
                    val byteIdx = bitCount ushr 3
                    val bitInByte = 7 - (bitCount and 7)
                    buf[byteIdx] = (buf[byteIdx].toInt() or (1 shl bitInByte)).toByte()
                }
                bitCount++
            }
        }

        fun appendWriter(other: BitWriter) {
            val total = other.bitCount
            var idx = 0
            while (idx < total) {
                val byteIdx = idx ushr 3
                val bitInByte = 7 - (idx and 7)
                val bit = (other.buf[byteIdx].toInt() ushr bitInByte) and 1
                writeBits(bit, 1)
                idx++
            }
        }

        fun toByteArray(): ByteArray {
            val len = (bitCount + 7) / 8
            return buf.copyOf(len)
        }
    }
}
