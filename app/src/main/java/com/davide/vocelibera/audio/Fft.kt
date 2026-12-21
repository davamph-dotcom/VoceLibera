package com.davide.vocelibera.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * FFT per le dimensioni dei modelli MDX-Net: n = p * 2^k con p in {1,3,5}
 * (5120 = 5*1024, 6144 = 3*2048). Decomposizione DIT: p FFT radix-2 sulle
 * sottosequenze a passo p, poi ricombinazione con farfalle radix-p.
 * Niente allocazioni nel percorso caldo: buffer riusati.
 * Verificata contro DFT diretta (errore ~5e-6) nelle due dimensioni usate.
 */
class Fft(private val n: Int) {
    private val p: Int = when {
        n % 3 == 0 -> 3
        n % 5 == 0 -> 5
        else -> 1
    }
    private val m: Int = n / p // potenza di 2
    private val rev: IntArray
    private val subRe = FloatArray(p * m)
    private val subIm = FloatArray(p * m)
    private val twRe = FloatArray(m / 2)
    private val twIm = FloatArray(m / 2)
    private val combRe = FloatArray(p * m) // W_n^{s*k}
    private val combIm = FloatArray(p * m)
    private val rootRe = FloatArray(p * p) // W_p^{s*t}
    private val rootIm = FloatArray(p * p)

    init {
        require(m and (m - 1) == 0) { "FFT size non supportata: $n" }
        val bits = Integer.numberOfTrailingZeros(m)
        rev = IntArray(m) { i -> Integer.reverse(i) ushr (32 - bits) }
        for (i in 0 until m / 2) {
            val a = -2.0 * PI * i / m
            twRe[i] = cos(a).toFloat(); twIm[i] = sin(a).toFloat()
        }
        for (s in 0 until p) {
            for (k in 0 until m) {
                val a = -2.0 * PI * s * k / n
                combRe[s * m + k] = cos(a).toFloat()
                combIm[s * m + k] = sin(a).toFloat()
            }
            for (t in 0 until p) {
                val a = -2.0 * PI * s * t / p
                rootRe[s * p + t] = cos(a).toFloat()
                rootIm[s * p + t] = sin(a).toFloat()
            }
        }
    }

    /** FFT in place su re/im di lunghezza n. */
    fun forward(re: FloatArray, im: FloatArray) {
        if (p == 1) {
            radix2(re, im, 0)
            return
        }
        for (s in 0 until p) {
            val base = s * m
            for (i in 0 until m) {
                subRe[base + i] = re[i * p + s]
                subIm[base + i] = im[i * p + s]
            }
            radix2(subRe, subIm, base)
        }
        // X[k + t*m] = sum_s W_n^{s*(k+t*m)} * sub_s[k]
        for (k in 0 until m) {
            for (t in 0 until p) {
                var sr = 0f
                var si = 0f
                for (s in 0 until p) {
                    val cr = combRe[s * m + k]; val ci = combIm[s * m + k]
                    val rr = rootRe[s * p + t]; val ri = rootIm[s * p + t]
                    val wr = cr * rr - ci * ri
                    val wi = cr * ri + ci * rr
                    val xr = subRe[s * m + k]; val xi = subIm[s * m + k]
                    sr += xr * wr - xi * wi
                    si += xr * wi + xi * wr
                }
                re[k + t * m] = sr
                im[k + t * m] = si
            }
        }
    }

    /** IFFT in place (con scala 1/n). */
    fun inverse(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) im[i] = -im[i]
        forward(re, im)
        val scale = 1f / n
        for (i in 0 until n) {
            re[i] *= scale
            im[i] = -im[i] * scale
        }
    }

    private fun radix2(re: FloatArray, im: FloatArray, off: Int) {
        for (i in 0 until m) {
            val j = rev[i]
            if (j > i) {
                var tmp = re[off + i]; re[off + i] = re[off + j]; re[off + j] = tmp
                tmp = im[off + i]; im[off + i] = im[off + j]; im[off + j] = tmp
            }
        }
        var len = 2
        while (len <= m) {
            val half = len / 2
            val step = m / len
            var i = 0
            while (i < m) {
                for (j in 0 until half) {
                    val wr = twRe[j * step]; val wi = twIm[j * step]
                    val a = off + i + j; val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
    }
}
