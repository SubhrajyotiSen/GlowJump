package com.example.glowjump.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import com.example.glowjump.game.PlankKind
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Plays the game's sound effects, all of which are synthesized at runtime.
 *
 * The one-shot samples are rendered once on a background thread and then mixed, with overlap, on a
 * dedicated audio thread that streams PCM to an [AudioTrack]. Nothing is read from disk, so the app
 * ships no audio assets.
 *
 * [start] and [stop] follow the activity lifecycle: the audio thread and the track only exist
 * while the game is in the foreground.
 */
class SoundEngine {

    private class Voice(
        val samples: FloatArray,
        val gainLeft: Float,
        val gainRight: Float,
    ) {
        var position = 0
    }

    private val voices = CopyOnWriteArrayList<Voice>()
    private val preloader = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "glowjump-sfx").apply { isDaemon = true }
    }

    @Volatile private var pings: Array<FloatArray> = emptyArray()
    @Volatile private var boostSound: FloatArray = Empty
    @Volatile private var crackSound: FloatArray = Empty
    @Volatile private var explosionSound: FloatArray = Empty

    @Volatile private var running = false
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var lastRailTime = 0L

    init {
        preloader.execute { renderAll() }
    }

    /** Opens the audio track and starts the mixing thread. */
    fun start() {
        if (running) return
        val minBuffer = AudioTrack.getMinBufferSize(
            SampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return
        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(max(minBuffer, BlockFrames * Channels * ShortsPerSample * 3))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        if (audioTrack.state != AudioTrack.STATE_INITIALIZED) {
            audioTrack.release()
            return
        }
        track = audioTrack
        running = true
        try {
            audioTrack.play()
        } catch (_: IllegalStateException) {
            running = false
            track = null
            audioTrack.release()
            return
        }
        thread = Thread({ mix(audioTrack) }, "glowjump-audio").apply {
            isDaemon = true
            start()
        }
    }

    /** Stops the mixing thread and releases the audio track. */
    fun stop() {
        if (!running) return
        running = false
        thread?.join(400)
        thread = null
        track?.let { audioTrack ->
            // stop() throws if the track was never started; it is released either way.
            try {
                audioTrack.stop()
            } catch (_: IllegalStateException) {
            }
            audioTrack.release()
        }
        track = null
        voices.clear()
    }

    /** Stops playback and abandons any sound that has not finished rendering. */
    fun release() {
        stop()
        preloader.shutdownNow()
    }

    /**
     * The orb landing on a plank: a metallic ring pitched to a pentatonic scale, so a run of
     * bounces plays as a melody rather than repeating one note.
     *
     * @param count how many bounces have happened so far; it selects the note.
     * @param pan stereo position in -1..1.
     */
    fun bounce(kind: PlankKind, count: Int, pan: Float) {
        val notes = pings
        if (notes.isEmpty()) return
        val note = notes[Melody[count.mod(Melody.size)]]
        when (kind) {
            PlankKind.Steel, PlankKind.Moving -> play(note, 0.85f, pan)
            PlankKind.Fragile -> {
                play(note, 0.5f, pan)
                play(crackSound, 0.75f, pan)
            }
            PlankKind.Boost -> {
                play(note, 0.6f, pan)
                play(boostSound, 0.8f, pan)
            }
        }
    }

    /** The orb rebounding off a side rail: a quiet, low version of the ring. */
    fun rail(pan: Float) {
        val now = System.nanoTime()
        if (now - lastRailTime < RailCooldownNanos) return
        lastRailTime = now
        pings.firstOrNull()?.let { play(it, 0.28f, pan) }
    }

    /** The orb shattering on the bottom of the screen. */
    fun explode(pan: Float) {
        play(explosionSound, 1f, pan)
    }

    private fun play(samples: FloatArray, gain: Float, pan: Float) {
        if (!running || samples.isEmpty() || voices.size >= MaxVoices) return
        // Equal-power panning across the stereo field.
        val angle = (pan.coerceIn(-1f, 1f) + 1f) * (PI.toFloat() / 4f)
        voices += Voice(
            samples = samples,
            gainLeft = gain * MasterGain * cos(angle),
            gainRight = gain * MasterGain * sin(angle),
        )
    }

    /** Fills [BlockFrames] stereo frames at a time, for as long as the engine is running. */
    private fun mix(audioTrack: AudioTrack) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val mix = FloatArray(BlockFrames * Channels)
        val pcm = ShortArray(BlockFrames * Channels)
        while (running) {
            mix.fill(0f)
            for (voice in voices) {
                val frames = min(BlockFrames, voice.samples.size - voice.position)
                for (i in 0 until frames) {
                    val sample = voice.samples[voice.position + i]
                    mix[2 * i] += sample * voice.gainLeft
                    mix[2 * i + 1] += sample * voice.gainRight
                }
                voice.position += frames
            }
            voices.removeAll { it.position >= it.samples.size }
            for (i in mix.indices) {
                pcm[i] = (mix[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            }
            if (audioTrack.write(pcm, 0, pcm.size) < 0) break
        }
    }

    // ---------------------------------------------------------------- synthesis

    private fun renderAll() {
        pings = Array(Scale.size) { ping(Scale[it]) }
        boostSound = boost()
        crackSound = crack()
        explosionSound = explosion()
    }

    /**
     * An orb striking a metal plank: a short thump and a click for the impact, and a ring built
     * from the partials of a struck metal bar. The first two partials are harmonic, which keeps
     * the note sweet, and the higher ones are inharmonic, which makes it sound like metal.
     */
    private fun ping(fundamental: Double): FloatArray {
        val out = FloatArray((SampleRate * 1.3).toInt())
        val partials = arrayOf(
            Triple(1.000, 1.00, 1.00),
            Triple(2.000, 0.30, 0.75),
            Triple(2.756, 0.42, 0.50),
            Triple(5.404, 0.18, 0.28),
            Triple(8.933, 0.07, 0.14),
        )
        for ((ratio, amplitude, decay) in partials) {
            val frequency = fundamental * ratio
            if (frequency < SampleRate * 0.45) addBell(out, 0.0, frequency, amplitude, decay)
        }

        val noise = Random(fundamental.toBits())
        val sweepTau = 0.03
        for (i in out.indices) {
            val t = i.toDouble() / SampleRate
            // The thump falls from about 180 Hz to 58 Hz within a few hundredths of a second.
            val phase = 2.0 * PI * (58.0 * t + 120.0 * sweepTau * (1.0 - exp(-t / sweepTau)))
            out[i] += (0.5 * exp(-t / 0.04) * sin(phase)).toFloat()
            out[i] += (0.3 * exp(-t / 0.0025) * noise.nextDouble(-1.0, 1.0)).toFloat()
        }
        return finish(out, 0.85f)
    }

    /** A boost plank: a rising whoosh under a bright fifth that rings out. */
    private fun boost(): FloatArray {
        val out = FloatArray((SampleRate * 0.8).toInt())
        val rise = 0.26
        for (i in out.indices) {
            val t = i.toDouble() / SampleRate
            if (t >= rise) break
            val u = t / rise
            // Integrating the frequency 320 + 1300·u² gives the phase of the sweep.
            val phase = 2.0 * PI * (320.0 * t + 1300.0 * t * t * t / (3.0 * rise * rise))
            out[i] += (0.45 * sin(PI * u) * sin(phase)).toFloat()
        }
        addBell(out, 0.0, 1046.50, 0.7, 0.6)
        addBell(out, 0.03, 1567.98, 0.5, 0.55)
        return finish(out, 0.85f)
    }

    /** A fragile plank giving way: a burst of dull noise, a low knock and three splinter clicks. */
    private fun crack(): FloatArray {
        val out = FloatArray((SampleRate * 0.4).toInt())
        val noise = Random(7)
        var filtered = 0.0
        for (i in out.indices) {
            val t = i.toDouble() / SampleRate
            filtered += 0.35 * (noise.nextDouble(-1.0, 1.0) - filtered)
            out[i] += (0.9 * filtered * exp(-t / 0.035)).toFloat()
        }
        addBell(out, 0.0, 140.0, 0.8, 0.07)
        addBell(out, 0.0, 1700.0, 0.5, 0.05)
        addBell(out, 0.045, 1250.0, 0.5, 0.05)
        addBell(out, 0.10, 900.0, 0.5, 0.05)
        return finish(out, 0.8f)
    }

    /** The orb exploding: a boom, a noise burst that darkens as it decays, and a spray of shards. */
    private fun explosion(): FloatArray {
        val out = FloatArray((SampleRate * 1.5).toInt())
        val noise = Random(11)
        var filtered = 0.0
        val rumbleTau = 0.12
        for (i in out.indices) {
            val t = i.toDouble() / SampleRate
            // A one-pole low-pass whose cutoff falls from about 5 kHz to 180 Hz.
            val cutoff = 180.0 + 5200.0 * exp(-t / 0.22)
            val blend = 1.0 - exp(-2.0 * PI * cutoff / SampleRate)
            filtered += blend * (noise.nextDouble(-1.0, 1.0) - filtered)
            val rumble = 2.0 * PI * (34.0 * t + 70.0 * rumbleTau * (1.0 - exp(-t / rumbleTau)))
            out[i] += (1.6 * filtered * exp(-t / 0.33) + exp(-t / 0.28) * sin(rumble)).toFloat()
        }
        repeat(9) {
            addBell(
                out = out,
                start = noise.nextDouble(0.0, 0.35),
                frequency = 2200.0 + noise.nextDouble(0.0, 4200.0),
                amplitude = 0.22,
                decay = 0.06 + noise.nextDouble(0.0, 0.08),
            )
        }
        return finish(out, 0.9f)
    }

    /** Adds a decaying sine starting at [start] seconds. */
    private fun addBell(
        out: FloatArray,
        start: Double,
        frequency: Double,
        amplitude: Double,
        decay: Double,
    ) {
        val first = (start * SampleRate).toInt()
        val step = 2.0 * PI * frequency / SampleRate
        // -60 dB after `decay` seconds.
        val fade = exp(-6.9 / (decay * SampleRate))
        var level = amplitude
        for (i in first until out.size) {
            out[i] += (level * sin(step * (i - first))).toFloat()
            level *= fade
            if (level < 1e-5) break
        }
    }

    /** Fades the edges of [out] so it never clicks, and scales it to [peak]. */
    private fun finish(out: FloatArray, peak: Float): FloatArray {
        val attack = (SampleRate * 0.001).toInt()
        for (i in 0 until min(attack, out.size)) out[i] *= i / attack.toFloat()
        val release = (SampleRate * 0.02).toInt()
        for (i in 0 until min(release, out.size)) out[out.size - 1 - i] *= i / release.toFloat()
        var loudest = 0f
        for (sample in out) loudest = max(loudest, abs(sample))
        if (loudest > 0f) {
            val scale = peak / loudest
            for (i in out.indices) out[i] *= scale
        }
        return out
    }

    private companion object {
        const val SampleRate = 44100
        const val Channels = 2
        const val ShortsPerSample = 2
        const val BlockFrames = 512
        const val MaxVoices = 12
        const val MasterGain = 0.7f
        const val RailCooldownNanos = 120_000_000L
        val Empty = FloatArray(0)

        /** C major pentatonic, C5 to E6. */
        val Scale = doubleArrayOf(
            523.25, 587.33, 659.25, 783.99, 880.00, 1046.50, 1174.66, 1318.51,
        )

        /** Which scale degree each successive bounce plays. */
        val Melody = intArrayOf(0, 2, 3, 5, 7, 5, 3, 2, 0, 2, 4, 5, 4, 3, 2, 1)
    }
}
