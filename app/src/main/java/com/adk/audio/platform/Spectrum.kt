package com.adk.audio.platform

import kotlin.math.*

data class Light(val red: Float = 0f, val green: Float = 0f, val blue: Float = 0f, val level: Float = 0f,
    val bassX: Float = 0f, val midX: Float = 0f, val highX: Float = 0f,
    val bandLevels: List<Float> = emptyList())

internal fun Light.bandLevel(frequency: Int): Float =
    bandLevels.getOrNull(GraphicBands.centers.indexOf(frequency)) ?: 0f

/** Reuse one Hann window and radix-2 FFT scratch space. Input is unsigned mono PCM. */
class Spectrum(private val size: Int, sampleRate: Int) {
    init { require(size in 128..4096 && size.countOneBits() == 1 && sampleRate > 0) }
    private val real = FloatArray(size)
    private val imag = FloatArray(size)
    private val cosines = FloatArray(size/2) { cos(2*PI*it/size).toFloat() }
    private val sines = FloatArray(size/2) { -sin(2*PI*it/size).toFloat() }
    private val window = FloatArray(size) { (.5 - .5*cos(2*PI*it/size)).toFloat() }
    private val reversed = IntArray(size) { Integer.reverse(it) ushr (32-size.countTrailingZeroBits()) }
    private val hz = sampleRate.toFloat()/size
    private val meterCenters = GraphicBands.centers.map { it / 1000f }
    private val meterEdges = floatArrayOf(20f) + FloatArray(meterCenters.size - 1) {
        sqrt(meterCenters[it] * meterCenters[it + 1])
    } + floatArrayOf(20000f)
    // Share coarse FFT bins by their overlap with each display band. This is a
    // visual energy estimate, not calibrated SPL or an EQ control/readback.
    private val meterWeights = Array(size / 2) { bin -> FloatArray(meterCenters.size) { band ->
        // At 96/192 kHz a short device capture has no separate 31 Hz bin.
        // Share the observed first-bin low-frequency energy down to 20 Hz
        // rather than leaving the first meter permanently zero. Such low
        // bands are coarse estimates until the capture resolution allows separation.
        val binLow = if (bin == 1) minOf((bin - .5f) * hz, 20f) else (bin - .5f) * hz
        val binHigh = (bin + .5f) * hz
        val low = maxOf(binLow, meterEdges[band])
        val high = minOf(binHigh, meterEdges[band + 1], sampleRate / 2f)
        ((high - low) / (binHigh - binLow)).coerceIn(0f, 1f)
    } }
    private val meterScale = 2f / (size * window.sumOf { (it * it).toDouble() }.toFloat())
    private val monoMeter = FloatArray(meterCenters.size)
    private val leftMeter = FloatArray(meterCenters.size)
    private val rightMeter = FloatArray(meterCenters.size)
    private val dark = Light()
    private var previous = dark

    private data class Energy(val low: Float = 0f, val mid: Float = 0f, val high: Float = 0f, val power: Float = 0f,
        val bands: FloatArray? = null)
    private val silent = Energy()
    private val input = FloatArray(size)

    fun analyze(bytes: ByteArray): Light {
        require(bytes.size == size)
        var i = 1
        while (i < size && bytes[i] == bytes[0]) i++
        if (i == size) return display(silent, silent)
        for (sample in input.indices) input[sample] = (bytes[sample].toInt() and 255).toFloat()
        val mono = analyzeChannel()
        return display(mono,mono)
    }

    fun analyzeStereo(interleaved: ShortArray): Light {
        require(interleaved.size == 2*size)
        // One complex FFT contains both real signals. Neither a sum nor a
        // downmix: opposite-phase content must remain visible.
        var same = 0
        while (same < size && interleaved[2*same] == interleaved[2*same+1]) same++
        if (same == size) {
            var i = 1
            while (i < size && interleaved[2*i] == interleaved[0]) i++
            if (i == size) return display(silent, silent)
            for (j in input.indices) input[j] = interleaved[j*2]/256f
            val mono = analyzeChannel()
            return display(mono, mono)
        }
        var lsum = 0
        var rsum = 0
        for (i in 0 until size) {
            lsum += interleaved[2*i].toInt()
            rsum += interleaved[2*i+1].toInt()
        }
        val ldc = lsum / size.toFloat()
        val rdc = rsum / size.toFloat()
        var lp = 0f
        var rp = 0f
        for (i in 0 until size) {
            val l = (interleaved[2*i] - ldc) / 256f
            val r = (interleaved[2*i+1] - rdc) / 256f
            lp += l*l
            rp += r*r
            real[reversed[i]] = l*window[i]
            imag[reversed[i]] = r*window[i]
        }
        if (lp < size*.00001f && rp < size*.00001f) return display(silent, silent)
        transform()
        var lb = 0f; var lm = 0f; var lh = 0f
        var rb = 0f; var rm = 0f; var rh = 0f
        leftMeter.fill(0f)
        rightMeter.fill(0f)
        for (i in 1 until size/2) {
            val f = i*hz
            if (f < 20) continue
            if (f > 20000) break
            // L=(Z[k]+conj(Z[N-k]))/2, R=(Z[k]-conj(Z[N-k]))/(2j)
            val lr = real[i] + real[size-i]
            val li = imag[i] - imag[size-i]
            val rr = imag[i] + imag[size-i]
            val ri = real[size-i] - real[i]
            val l = (lr*lr + li*li)*.25f
            val r = (rr*rr + ri*ri)*.25f
            for (band in meterCenters.indices) {
                leftMeter[band] += l * meterWeights[i][band]
                rightMeter[band] += r * meterWeights[i][band]
            }
            when {
                f < 250 -> { lb += l; rb += r }
                f < 4000 -> { lm += l; rm += r }
                else -> { lh += l; rh += r }
            }
        }
        return display(if (lp < size*.00001f) silent else Energy(lb,lm,lh,lp,leftMeter),
            if (rp < size*.00001f) silent else Energy(rb,rm,rh,rp,rightMeter))
    }

    private fun analyzeChannel(): Energy {
        val dc = input.sum()/size
        var power = 0f
        for (i in 0 until size) {
            val value = input[i] - dc
            power += value*value
            real[reversed[i]] = value*window[i]
        }
        if (power < size*.00001f) return silent
        imag.fill(0f)
        transform()
        var bass = 0f
        var mids = 0f
        var highs = 0f
        monoMeter.fill(0f)
        for (i in 1 until size/2) {
            val frequency = i*hz
            val energy = real[i]*real[i] + imag[i]*imag[i]
            for (band in meterCenters.indices) monoMeter[band] += energy * meterWeights[i][band]
            when {
                frequency < 20 -> continue
                frequency < 250 -> bass += energy
                frequency < 4000 -> mids += energy
                frequency <= 20000 -> highs += energy
                else -> break
            }
        }
        return Energy(bass,mids,highs,power,monoMeter)
    }

    private fun transform() {
        var half = 1
        while (half < size) {
            val stride = size/(2*half)
            var start = 0
            while (start < size) {
                for (j in 0 until half) {
                    val i = start+j
                    val k = i+half
                    val c = cosines[j*stride]
                    val s = sines[j*stride]
                    val re = c*real[k] - s*imag[k]
                    val im = c*imag[k] + s*real[k]
                    real[k] = real[i] - re
                    imag[k] = imag[i] - im
                    real[i] += re
                    imag[i] += im
                }
                start += 2*half
            }
            half *= 2
        }
    }

    private fun display(left: Energy, right: Energy): Light {
        if (left === silent && right === silent && previous === dark) return dark
        val bass = left.low + right.low
        val mids = left.mid + right.mid
        val highs = left.high + right.high
        val norm = max(.001f,bass+mids+highs)
        val level = (ln1p(sqrt((left.power + right.power)/(2*size)))/ln1p(128f)).coerceIn(0f,1f)
        val r = sqrt(bass/norm)*level
        val g = sqrt(mids/norm)*level
        val b = sqrt(highs/norm)*level
        // L/R power centroid per band. Do not give noise and silent channels a moving source.
        fun pan(l: Float, r: Float, old: Float): Float {
            if (level == 0f) return old
            if (l+r < .0005f*norm) return old
            return old*.895f + (r-l)/(r+l)*.105f
        }
        fun blend(old: Float, next: Float): Float {
            val result = old + (next-old)*if (next > old) .17f else .07f
            return if (result < .004f) 0f else result
        }
        val p = previous
        previous = Light(blend(p.red,r),blend(p.green,g),blend(p.blue,b),blend(p.level,level),
            pan(left.low,right.low,p.bassX),pan(left.mid,right.mid,p.midX),pan(left.high,right.high,p.highX),
            List(meterCenters.size) { index ->
                val energy = ((left.bands?.get(index) ?: 0f) + (right.bands?.get(index) ?: 0f)) * .5f
                val rms = sqrt((energy * meterScale).coerceAtLeast(0f))
                val target = (ln1p(rms) / ln1p(128f)).coerceIn(0f, 1f)
                val old = p.bandLevels.getOrElse(index) { 0f }
                val result = old + (target - old) * if (target > old) .55f else .18f
                if (result < .005f) 0f else result
            })
        if (previous.level == 0f) previous = dark
        return previous
    }
}
