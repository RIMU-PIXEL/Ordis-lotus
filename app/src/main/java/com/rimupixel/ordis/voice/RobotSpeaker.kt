package com.rimupixel.ordis.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Log
import com.rimupixel.ordis.Prefs
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Voz con "Efecto Ordis": cada oración se sintetiza a un WAV temporal (synthesizeToFile), se le aplica
 * [RobotDsp] y se reproduce con AudioTrack en streaming.
 *
 * Dos hilos: "síntesis" (TTS → WAV → DSP, ya va preparando la oración siguiente mientras suena la actual)
 * y "reproducción" (una única cola ordenada). Cada lectura lleva un número de generación; [stop] lo sube,
 * vacía las colas y corta el audio, así lo viejo se descarta solo.
 * Si una oración falla, se lee con speak() normal en su turno (fallback); tras dos fallos seguidos
 * el efecto se desactiva para esta sesión y [broken] queda en true.
 */
internal class RobotSpeaker(
    context: Context,
    private val tts: TextToSpeech,
    private val waiters: ConcurrentHashMap<String, CompletableFuture<Boolean>>,
    /** Se llama (desde el hilo de reproducción) cuando una oración empieza a sonar, con su texto para subtítulos. */
    private val onSentenceStart: (String) -> Unit = {},
) {
    private val appCtx = context.applicationContext
    private val dir = File(appCtx.cacheDir, "ordis_tts").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    private val gen = AtomicInteger(0)
    private val ids = AtomicInteger(0)
    @Volatile private var failures = 0
    @Volatile var broken = false
        private set
    @Volatile private var alive = true
    /** Hay una oración sintetizándose o sonando ahora mismo. */
    @Volatile private var synthBusy = false
    @Volatile private var playBusy = false

    /** true mientras haya algo por decir (encolado, sintetizándose o sonando). */
    val isActive: Boolean
        get() = synthBusy || playBusy || synthQueue.isNotEmpty() || playQueue.isNotEmpty()

    private class Job(val gen: Int, val text: String, val glitch: Boolean, val display: String, val pauseMs: Int = 0)
    private sealed class Play(val gen: Int, val display: String) {
        class Pcm(gen: Int, display: String, val data: ShortArray, val rate: Int) : Play(gen, display)
        class Fallback(gen: Int, display: String, val text: String, val pauseMs: Int = 0) : Play(gen, display)
    }

    private val synthQueue = LinkedBlockingQueue<Job>()
    private val playQueue = LinkedBlockingQueue<Play>()

    /** Encola una oración ya limpia para TTS. [rawForGlitch] es el texto original (para ver si trae MAYÚSCULAS!). */
    fun enqueue(ttsText: String, rawForGlitch: String, display: String = "", pauseMs: Int = 0) {
        if (ttsText.isBlank()) return
        // El glitch sólo en el pedazo que trae el grito en MAYÚSCULAS, no en toda la respuesta.
        val glitch = CAPS_EXCLAIM.containsMatchIn(display.ifBlank { rawForGlitch }) && Random.nextFloat() < GLITCH_PROB
        synthQueue.offer(Job(gen.get(), ttsText, glitch, display, pauseMs))
    }

    /** Corta todo: lo que suena, lo que se está sintetizando y lo encolado. */
    fun stop() {
        gen.incrementAndGet()
        synthQueue.clear()
        playQueue.clear()
        // Destraba al hilo de síntesis si estaba esperando un onDone.
        waiters.values.forEach { it.complete(false) }
    }

    fun shutdown() {
        stop()
        alive = false
        synthThread.interrupt()
        playThread.interrupt()
        dir.listFiles()?.forEach { it.delete() }
    }

    // ---------- hilo de síntesis ----------

    private fun synthLoop() {
        while (alive) {
            val job = (try { synthQueue.poll(500, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { null }) ?: continue
            if (job.gen != gen.get()) continue
            synthBusy = true
            try {
                val pcm = runCatching { synthesize(job) }.onFailure { Log.w(TAG, "robot synth", it) }.getOrNull()
                if (job.gen != gen.get()) continue
                if (pcm != null) {
                    failures = 0
                    val intensity = Prefs.robotIntensity(appCtx) / 100f
                    val out = runCatching { RobotDsp.process(pcm, intensity, job.glitch) }.getOrNull()
                    if (out != null) {
                        if (CAPS_EXCLAIM.containsMatchIn(job.display)) boost(out)
                        val padded = if (job.pauseMs > 0) out.copyOf(out.size + pcm.sampleRate * job.pauseMs / 1000) else out
                        playQueue.offer(Play.Pcm(job.gen, job.display, padded, pcm.sampleRate)); continue
                    }
                }
                failures++
                if (failures >= 2) broken = true
                playQueue.offer(Play.Fallback(job.gen, job.display, job.text, job.pauseMs))
            } finally {
                synthBusy = false
            }
        }
    }

    private fun synthesize(job: Job): PcmMono? {
        val id = "ordis-r${ids.incrementAndGet()}"
        val file = File(dir, "$id.wav")
        val waiter = CompletableFuture<Boolean>()
        waiters[id] = waiter
        try {
            val params = Bundle()
            // Gritos en MAYÚSCULAS con "¡...!": más agudo, un toque más rápido y más fuerte (ver writePcm/padding).
            val shout = CAPS_EXCLAIM.containsMatchIn(job.display)
            if (shout) {
                runCatching { tts.setPitch(Prefs.pitch(appCtx) * SHOUT_PITCH) }
                runCatching { tts.setSpeechRate(Prefs.speechRate(appCtx) * SHOUT_RATE) }
            }
            val rc = try { tts.synthesizeToFile(job.text, params, file, id) } finally {
                if (shout) {
                    runCatching { tts.setPitch(Prefs.pitch(appCtx)) }
                    runCatching { tts.setSpeechRate(Prefs.speechRate(appCtx)) }
                }
            }
            if (rc != TextToSpeech.SUCCESS) return null
            val timeoutMs = 6000L + job.text.length * 60L
            val ok = runCatching { waiter.get(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (!ok || job.gen != gen.get()) return null
            return WavReader.readPcm16(file)
        } finally {
            waiters.remove(id)
            file.delete()
        }
    }

    // ---------- hilo de reproducción ----------

    private var track: AudioTrack? = null
    private var trackRate = 0
    private var written = 0L
    private var lastGen = -1

    private fun playLoop() {
        while (alive) {
            val g = gen.get()
            if (g != lastGen) { cutAudio(); lastGen = g }
            val item = (try { playQueue.poll(40, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { null }) ?: continue
            if (item.gen != gen.get()) continue
            playBusy = true
            try {
                if (item.display.isNotBlank()) {
                    if (item is Play.Fallback) drain(item.gen) // que el subtítulo no se adelante al audio
                    runCatching { onSentenceStart(item.display) }
                }
                when (item) {
                    is Play.Pcm -> runCatching { writePcm(item) }.onFailure {
                        Log.w(TAG, "robot play", it); releaseTrack()
                    }
                    is Play.Fallback -> playFallback(item)
                }
            } finally {
                playBusy = false
            }
        }
        releaseTrack()
    }

    private fun ensureTrack(rate: Int): AudioTrack {
        track?.let { if (trackRate == rate) return it }
        releaseTrack()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(min * 2, rate / 5 * 2)) // ~100–200 ms
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        track = t
        trackRate = rate
        written = 0
        return t
    }

    private fun writePcm(item: Play.Pcm) {
        val t = ensureTrack(item.rate)
        if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
        val step = maxOf(256, item.rate / 50) // ~20 ms por escritura, para poder cortar rápido
        var off = 0
        while (off < item.data.size) {
            if (item.gen != gen.get() || !alive) return
            val n = minOf(step, item.data.size - off)
            val w = t.write(item.data, off, n)
            if (w < 0) throw IllegalStateException("AudioTrack.write=$w")
            off += w
            written += w
        }
    }

    /** Corta lo que está sonando (sólo desde el hilo de reproducción). Se recrea en la próxima oración. */
    private fun cutAudio() {
        if (track != null) releaseTrack()
    }

    /** Espera a que termine de sonar lo que ya se escribió (para no pisarse con un speak() de respaldo). */
    private fun drain(myGen: Int) {
        val t = track ?: return
        val deadline = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < deadline && myGen == gen.get()) {
            val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(written)
            if (head >= written) break
            try { Thread.sleep(15) } catch (e: InterruptedException) { return }
        }
    }

    private fun playFallback(item: Play.Fallback) {
        drain(item.gen)
        if (item.gen != gen.get()) return
        val id = "ordis-f${ids.incrementAndGet()}"
        val waiter = CompletableFuture<Boolean>()
        waiters[id] = waiter
        try {
            val rc = runCatching { tts.speak(item.text, TextToSpeech.QUEUE_ADD, null, id) }.getOrDefault(TextToSpeech.ERROR)
            if (rc != TextToSpeech.SUCCESS) return
            val timeoutMs = 10000L + item.text.length * 120L
            runCatching { waiter.get(timeoutMs, TimeUnit.MILLISECONDS) }
            if (item.pauseMs > 0 && item.gen == gen.get()) try { Thread.sleep(item.pauseMs.toLong()) } catch (ie: InterruptedException) {}
        } finally {
            waiters.remove(id)
        }
    }

    // Al final de la clase: los hilos arrancan cuando todos los campos ya están inicializados.
    private val synthThread = Thread({ synthLoop() }, "ordis-robot-synth").apply { isDaemon = true; start() }
    private val playThread = Thread({ playLoop() }, "ordis-robot-play").apply {
        isDaemon = true; priority = Thread.MAX_PRIORITY; start()
    }

    private fun releaseTrack() {
        track?.let { runCatching { it.pause(); it.flush() }; runCatching { it.release() } }
        track = null
        trackRate = 0
        written = 0
    }

    companion object {
        private const val TAG = "OrdisRobot"
        private const val GLITCH_PROB = 0.25f
        /** Exclamaciones en mayúsculas al estilo Ordis: "¡OPERADOR!", "SISTEMAS!". */
        private const val SHOUT_PITCH = 1.22f
        private const val SHOUT_RATE = 1.08f
        private const val SHOUT_GAIN = 1.35f

        /** Sube el volumen del grito con un limitador suave (sin saturar feo). */
        private fun boost(a: ShortArray) {
            for (i in a.indices) {
                val x = a[i] / 32768f * SHOUT_GAIN
                val y = x / (1f + 0.35f * kotlin.math.abs(x))
                a[i] = (y.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
        }

        private val CAPS_EXCLAIM = Regex("[A-ZÁÉÍÓÚÑ]{3,}[^a-záéíóúñ]{0,3}!")
    }
}
