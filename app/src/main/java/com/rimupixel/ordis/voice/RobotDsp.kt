package com.rimupixel.ordis.voice

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Audio PCM mono en float (-1..1) con su frecuencia de muestreo. */
class PcmMono(val samples: FloatArray, val sampleRate: Int)

/** Lector mínimo de WAV PCM 16-bit (lo que escribe synthesizeToFile del TTS de Google: mono, 22050/24000 Hz). */
object WavReader {

    /** Devuelve null si el archivo no es un WAV PCM 16-bit legible. Estéreo se mezcla a mono. */
    fun readPcm16(file: File): PcmMono? {
        val bytes = runCatching { RandomAccessFile(file, "r").use { f ->
            val len = f.length()
            if (len < 44 || len > 64L * 1024 * 1024) return null
            ByteArray(len.toInt()).also { f.readFully(it) }
        } }.getOrNull() ?: return null

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (tag(bytes, 0) != "RIFF" || tag(bytes, 8) != "WAVE") return null
        var pos = 12
        var channels = 0
        var rate = 0
        var bits = 0
        var format = 0
        var dataOff = -1
        var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = tag(bytes, pos)
            val size = bb.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt " && body + 16 <= bytes.size) {
                format = bb.getShort(body).toInt() and 0xFFFF
                channels = bb.getShort(body + 2).toInt() and 0xFFFF
                rate = bb.getInt(body + 4)
                bits = bb.getShort(body + 14).toInt() and 0xFFFF
            } else if (id == "data") {
                dataOff = body
                // Algunos motores dejan el tamaño en 0 o 0xFFFFFFFF al escribir en streaming: usamos lo que hay.
                val remaining = bytes.size - body
                dataLen = if (size <= 0 || size > remaining) remaining else size
                break
            }
            if (size < 0 || body + size > bytes.size) break
            pos = body + size + (size and 1)
        }
        // format 1 = PCM; 0xFFFE = extensible (asumimos PCM si son 16 bits)
        if (dataOff < 0 || bits != 16 || channels !in 1..2 || rate !in 8000..48000) return null
        if (format != 1 && format != 0xFFFE) return null
        val frames = dataLen / (2 * channels)
        if (frames <= 0) return null
        val out = FloatArray(frames)
        var p = dataOff
        val inv = 1f / 32768f
        if (channels == 1) {
            for (i in 0 until frames) { out[i] = bb.getShort(p) * inv; p += 2 }
        } else {
            for (i in 0 until frames) {
                out[i] = (bb.getShort(p) + bb.getShort(p + 2)) * 0.5f * inv; p += 4
            }
        }
        return PcmMono(out, rate)
    }

    private fun tag(b: ByteArray, at: Int): String =
        if (at + 4 > b.size) "" else String(b, at, 4, Charsets.US_ASCII)
}

/**
 * Efecto "cefalón": todo en bucles simples sobre FloatArray (una oración tarda pocos ms).
 * Cadena: pasa-altos 150 Hz → modulación en anillo (~38 Hz, mezcla seca/húmeda) → flanger/peine
 * corto (8–12 ms, realimentación ~0.4) → bitcrush sutil → glitch opcional → normalizado + limitador.
 * [intensity] 0..1 escala todo; 0 = sólo pasa-altos y normalizado.
 */
object RobotDsp {

    fun process(src: PcmMono, intensity: Float, glitch: Boolean, rnd: Random = Random.Default): ShortArray {
        val k = intensity.coerceIn(0f, 1f)
        val sr = src.sampleRate.toFloat()
        var x = src.samples.copyOf()

        highPass(x, sr, 150f)

        if (k > 0f) {
            // Modulación en anillo: tono metálico. Seco/húmedo para que siga siendo inteligible.
            val wet = 0.15f + 0.55f * k
            val dry = 1f - wet
            val w = (2.0 * PI * 38.0 / sr)
            var ph = 0.0
            for (i in x.indices) {
                val c = sin(ph).toFloat()
                x[i] = x[i] * (dry + wet * c)
                ph += w
                if (ph > 2 * PI) ph -= 2 * PI
            }

            // Flanger/peine: retardo de ~10 ms ±2 ms con LFO lento y realimentación → resonancia metálica.
            val fb = 0.25f + 0.2f * k              // ≈0.37 a 60
            val mix = 0.25f + 0.35f * k
            val base = 0.010f * sr
            val depth = 0.002f * sr
            val bufLen = (0.016f * sr).toInt() + 4
            val buf = FloatArray(bufLen)
            var wpos = 0
            val lw = 2.0 * PI * 0.35 / sr
            var lph = 0.0
            for (i in x.indices) {
                val d = base + depth * sin(lph).toFloat()
                lph += lw
                var rp = wpos - d
                while (rp < 0) rp += bufLen
                val i0 = rp.toInt() % bufLen
                val i1 = (i0 + 1) % bufLen
                val frac = rp - rp.toInt()
                val delayed = buf[i0] * (1f - frac) + buf[i1] * frac
                val inp = x[i]
                buf[wpos] = inp + delayed * fb
                wpos = (wpos + 1) % bufLen
                x[i] = inp + delayed * mix
            }

            // Bitcrush sutil: sólo con intensidad alta, cuantiza un poco y mezcla poco.
            if (k > 0.4f) {
                val levels = (1 shl (14 - (4 * k).roundToInt())).toFloat() // 12–11 bits aprox.
                val m = 0.35f * k
                for (i in x.indices) {
                    val q = (x[i] * levels).roundToInt() / levels
                    x[i] = x[i] * (1f - m) + q * m
                }
            }

            if (glitch) x = glitchRepeat(x, sr, rnd)
        }

        fade(x, (0.004f * sr).toInt())
        return normalize(x)
    }

    /** Repite una sola vez un trozo de 40 ms en algún lugar del medio (con fundidos cortos). */
    private fun glitchRepeat(x: FloatArray, sr: Float, rnd: Random): FloatArray {
        val n = (0.040f * sr).toInt()
        if (x.size < n * 6) return x
        val start = n * 2 + rnd.nextInt(x.size - n * 5)
        val chunk = x.copyOfRange(start, start + n)
        fade(chunk, (0.003f * sr).toInt())
        val out = FloatArray(x.size + n)
        System.arraycopy(x, 0, out, 0, start + n)
        System.arraycopy(chunk, 0, out, start + n, n)
        System.arraycopy(x, start + n, out, start + 2 * n, x.size - start - n)
        return out
    }

    /** Biquad pasa-altos (RBJ, Q=0.707). */
    private fun highPass(x: FloatArray, sr: Float, fc: Float) {
        val w0 = 2.0 * PI * fc / sr
        val alpha = sin(w0) / (2.0 * 0.7071)
        val cw = cos(w0)
        val a0 = 1 + alpha
        val b0 = ((1 + cw) / 2 / a0).toFloat()
        val b1 = (-(1 + cw) / a0).toFloat()
        val b2 = b0
        val a1 = (-2 * cw / a0).toFloat()
        val a2 = ((1 - alpha) / a0).toFloat()
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        for (i in x.indices) {
            val x0 = x[i]
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x0; y2 = y1; y1 = y0
            x[i] = y0
        }
    }

    private fun fade(x: FloatArray, n: Int) {
        val m = minOf(n, x.size / 2)
        if (m <= 0) return
        for (i in 0 until m) {
            val g = i.toFloat() / m
            x[i] *= g
            x[x.size - 1 - i] *= g
        }
    }

    /** Normaliza a un pico de ~0.85 (ganancia máx. ×3) y limita suave lo que se pase. */
    private fun normalize(x: FloatArray): ShortArray {
        var peak = 0f
        var sum = 0.0
        for (v in x) { val a = abs(v); if (a > peak) peak = a; sum += v * v }
        val rms = if (x.isNotEmpty()) sqrt(sum / x.size).toFloat() else 0f
        var g = if (peak > 1e-4f) 0.85f / peak else 1f
        if (g > 3f) g = 3f
        // Si un pico aislado domina, dejamos subir un poco más y que el limitador lo aplaste.
        if (rms > 0f && rms * g < 0.12f) g = minOf(3f, g * 1.25f)
        val out = ShortArray(x.size)
        for (i in x.indices) {
            var v = x[i] * g
            val a = abs(v)
            if (a > 0.8f) {
                // Rodilla suave entre 0.8 y 1.0
                val over = a - 0.8f
                v = (0.8f + 0.2f * (over / (over + 0.2f))) * (if (v < 0) -1f else 1f)
            }
            out[i] = (v * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}
