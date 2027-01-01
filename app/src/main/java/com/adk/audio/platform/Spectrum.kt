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
    private val meterOffsets = IntArray(size / 2 + 1)
    private val meterFirstBand = IntArray(size / 2)
    // Store only nonzero overlaps, in consecutive band order for each bin.
    // Most bins touch one band; there is no need to multiply by ten weights.
    private val meterWeights = run {
        val weights = ArrayList<Float>(size / 2 + meterCenters.size)
        for (bin in 1 until size / 2) {
            meterOffsets[bin] = weights.size
            // Coarse captures share first-bin energy down to 20 Hz. The lowest
            // meters remain estimates until capture resolution separates them.
            val binLow = if (bin == 1) minOf((bin - .5f) * hz, 20f) else (bin - .5f) * hz
            val binHigh = (bin + .5f) * hz
            for (band in meterCenters.indices) {
                val low = maxOf(binLow, meterEdges[band])
                val high = minOf(binHigh, meterEdges[band + 1], sampleRate / 2f)
                if (high > low) {
                    if (weights.size == meterOffsets[bin]) meterFirstBand[bin] = band
                    weights.add(((high - low) / (binHigh - binLow)).coerceIn(0f, 1f))
                }
            }
        }
        meterOffsets[size / 2] = weights.size
        weights.toFloatArray()
    }
    private val meterScale = 2f / (size * window.sumOf { (it * it).toDouble() }.toFloat())
    private val logRange = ln1p(128f)
    private val monoMeter = FloatArray(meterCenters.size)
    private val leftMeter = FloatArray(meterCenters.size)
    private val rightMeter = FloatArray(meterCenters.size)
    private val dark = Light()
    private var previous = dark

    private class Energy(val bands: FloatArray? = null) {
        var low = 0f
        var mid = 0f
        var high = 0f
        var power = 0f
        fun update(low: Float, mid: Float, high: Float, power: Float): Energy {
            this.low = low; this.mid = mid; this.high = high; this.power = power
            return this
        }
    }
    private val silent = Energy()
    private val monoEnergy = Energy(monoMeter)
    private val leftEnergy = Energy(leftMeter)
    private val rightEnergy = Energy(rightMeter)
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
            // L=(Z[k]+conj(Z[N-k]))/2, R=(Z[k]-conj(Z[N-k]))/(2j)
            val lr = real[i] + real[size-i]
            val li = imag[i] - imag[size-i]
            val rr = imag[i] + imag[size-i]
            val ri = real[size-i] - real[i]
            val l = (lr*lr + li*li)*.25f
            val r = (rr*rr + ri*ri)*.25f
            var band = meterFirstBand[i]
            for (weight in meterOffsets[i] until meterOffsets[i + 1]) {
                leftMeter[band] += l * meterWeights[weight]
                rightMeter[band] += r * meterWeights[weight]
                band++
            }
            // A bin centred outside 20..20000 Hz may still overlap a meter.
            // Apply its overlap before the backdrop's centre-frequency cutoff.
            when {
                f < 20 -> continue
                f < 250 -> { lb += l; rb += r }
                f < 4000 -> { lm += l; rm += r }
                f <= 20000 -> { lh += l; rh += r }
                else -> break
            }
        }
        return display(if (lp < size*.00001f) silent else leftEnergy.update(lb,lm,lh,lp),
            if (rp < size*.00001f) silent else rightEnergy.update(rb,rm,rh,rp))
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
            var band = meterFirstBand[i]
            for (weight in meterOffsets[i] until meterOffsets[i + 1])
                monoMeter[band++] += energy * meterWeights[weight]
            when {
                frequency < 20 -> continue
                frequency < 250 -> bass += energy
                frequency < 4000 -> mids += energy
                frequency <= 20000 -> highs += energy
                else -> break
            }
        }
        return monoEnergy.update(bass,mids,highs,power)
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
        val level = (ln1p(sqrt((left.power + right.power)/(2*size)))/logRange).coerceIn(0f,1f)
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
                val target = (ln1p(rms) / logRange).coerceIn(0f, 1f)
                val old = p.bandLevels.getOrElse(index) { 0f }
                val result = old + (target - old) * if (target > old) .55f else .18f
                if (result < .005f) 0f else result
            })
        if (previous.level == 0f) previous = dark
        return previous
    }
}
