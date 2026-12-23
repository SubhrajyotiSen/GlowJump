package com.example.glowjump.game

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.example.glowjump.audio.SoundEngine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Where the game is in its lifecycle. */
enum class Phase {
    /** The orb idles on the start plank until the first tap. */
    Ready,

    /** A run is in progress. Falling off the bottom of the screen ends it. */
    Running,

    /** The orb has just hit the bottom of the screen. */
    Exploding,

    /** The explosion has played out; a tap starts a new run. */
    GameOver,
}

/** How a plank behaves, and how it is shaded. */
enum class PlankKind { Steel, Moving, Fragile, Boost }

/**
 * A plank the orb can bounce on.
 *
 * [top] and [x] are world coordinates in pixels, with `y` growing downwards. The values the
 * renderer reads are snapshot state, so the frame loop can move a plank without recomposing it.
 */
@Stable
class Plank(
    val id: Long,
    val kind: PlankKind,
    val width: Float,
    val top: Float,
    initialX: Float,
    private val originX: Float = initialX,
    private val travel: Float = 0f,
    private val speed: Float = 0f,
    private val phase: Float = 0f,
) {
    /** World x of the left edge. */
    var x by mutableFloatStateOf(initialX)
        private set

    /** How far the plank has been pushed down by an impact. Springs back to zero. */
    var sag by mutableFloatStateOf(0f)
        private set

    /** Brightness of the impact flash, fading from 1 to 0. */
    var flash by mutableFloatStateOf(0f)
        private set

    /** Where the orb struck, measured from the left edge. */
    var flashX by mutableFloatStateOf(0f)
        private set

    private var sagVelocity = 0f
    private var age = 0f

    fun update(dt: Float) {
        if (travel > 0f) {
            age += dt
            x = originX + travel * sin(age * speed + phase)
        }
        if (flash > 0f) flash = (flash - dt / FlashDuration).coerceAtLeast(0f)
        if (sag != 0f || sagVelocity != 0f) spring(dt)
    }

    /** Records an impact at [contactX], with the orb arriving at [impactSpeed] pixels per second. */
    fun hit(contactX: Float, impactSpeed: Float) {
        flash = 1f
        flashX = contactX
        sagVelocity = impactSpeed * SagKick
    }

    /** A damped spring, stepped finely enough to stay stable on a slow frame. */
    private fun spring(dt: Float) {
        val steps = max(1, ceil(dt / Tuning.MaxStep).toInt())
        val h = dt / steps
        repeat(steps) {
            sagVelocity += (-SpringStiffness * sag - SpringDamping * sagVelocity) * h
            sag += sagVelocity * h
        }
        if (abs(sag) < 0.1f && abs(sagVelocity) < 2f) {
            sag = 0f
            sagVelocity = 0f
        }
    }
}

/** A spark or shard. World coordinates, pixels and seconds. */
class Particle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var life: Float,
    val maxLife: Float,
    val radius: Float,
    val color: Color,
    val gravity: Float,
)

/**
 * The simulation: physics, level generation, scoring and effects.
 *
 * Everything the renderer shows is exposed as Compose snapshot state and is written from
 * [update], which the UI calls once per frame. The renderer reads that state from layout and draw
 * lambdas, so a frame costs no recomposition.
 *
 * @param density converts the dp-based [Tuning] constants to pixels.
 * @param sound plays the synthesized effects.
 * @param store persists the best score.
 */
class GameWorld(
    density: Density,
    private val sound: SoundEngine,
    private val store: ScoreStore,
    private val random: Random = Random.Default,
) {
    /** Pixels per dp. Everything in the world is stored in pixels. */
    val px = density.density

    val orbRadius = Tuning.OrbRadiusDp * px
    val plankHeight = Tuning.PlankHeightDp * px
    val railWidth = Tuning.RailWidthDp * px

    private val gravity = Tuning.GravityDp * px
    private val jumpSpeed = Tuning.JumpSpeedDp * px
    private val idleJumpSpeed = Tuning.IdleJumpSpeedDp * px
    private val boostSpeed = Tuning.BoostSpeedDp * px
    private val tiltAccel = Tuning.TiltAccelDp * px
    private val meter = Tuning.DpPerMeter * px

    /** Sideways speed below which a rail rebound is too gentle to be heard. */
    private val railImpactSpeed = 160f * px

    // Screen, in pixels. Known once the game surface has been laid out.
    var screenWidth by mutableFloatStateOf(0f)
        private set
    var screenHeight by mutableFloatStateOf(0f)
        private set
    private var initialized = false

    // Run state.
    var phase by mutableStateOf(Phase.Ready)
        private set
    var score by mutableIntStateOf(0)
        private set
    var best by mutableIntStateOf(store.best)
        private set
    var newBest by mutableStateOf(false)
        private set

    /** True while the player has frozen a run. */
    var paused by mutableStateOf(false)
        private set
    private var phaseTime = 0f

    // World. `cameraY` is the world y of the top edge of the screen.
    var cameraY by mutableFloatStateOf(0f)
        private set
    val planks = mutableStateListOf<Plank>()
    private var nextId = 0L
    private var startTop = 0f
    private var startOrbY = 0f
    private var peakY = 0f
    private var highestTop = 0f
    private var lastMainCenterX = 0f
    private var bounces = 0

    // Orb, in world coordinates.
    var orbX by mutableFloatStateOf(0f)
        private set
    var orbY by mutableFloatStateOf(0f)
        private set
    var orbVisible by mutableStateOf(true)
        private set
    var squash by mutableFloatStateOf(0f)
        private set
    var pulse by mutableFloatStateOf(0f)
        private set
    private var vx = 0f
    private var vy = 0f

    /** Vertical speed of the orb, in pixels per second. Positive is falling. */
    val orbVelocityY: Float
        get() = vy

    // Effects.
    /** Incremented every frame so per-frame drawing can invalidate itself. */
    var frame by mutableIntStateOf(0)
        private set
    var flashLight by mutableFloatStateOf(0f)
        private set
    var flashX by mutableFloatStateOf(0f)
        private set
    var flashY by mutableFloatStateOf(0f)
        private set
    var shake by mutableFloatStateOf(0f)
        private set
    var shock by mutableFloatStateOf(0f)
        private set
    internal val particles = ArrayList<Particle>(160)
    private val trail = ArrayDeque<Float>()
    private var trailClock = 0f

    // Steering input, each in -1..1. The UI writes these; the simulation adds them together.
    var tilt by mutableFloatStateOf(0f)
    var touch by mutableFloatStateOf(0f)

    /** Number of points in the orb's trail. */
    internal val trailCount: Int
        get() = trail.size / 2

    internal fun trailX(index: Int): Float = trail[index * 2]

    internal fun trailY(index: Int): Float = trail[index * 2 + 1]

    /** Called with the size of the game surface. The first call builds the opening screen. */
    fun resize(width: Float, height: Float) {
        if (initialized || width <= 0f || height <= 0f) return
        screenWidth = width
        screenHeight = height
        initialized = true
        resetLevel()
    }

    /** Starts the run, or restarts it after a game over. */
    fun onTap() {
        if (paused) return
        when (phase) {
            Phase.Ready -> startRun()
            Phase.GameOver -> if (phaseTime >= RetryDelay) {
                resetLevel()
                startRun()
            }
            Phase.Exploding, Phase.Running -> Unit
        }
    }

    /**
     * Freezes a run in progress, or lets it carry on from where it stopped. Pausing is only
     * possible while a run is in progress.
     */
    fun pause() = updatePaused(true)

    fun resume() = updatePaused(false)

    fun togglePause() = updatePaused(!paused)

    private fun updatePaused(value: Boolean) {
        if (value && phase != Phase.Running) return
        if (paused == value) return
        paused = value
        // Forget any finger that was steering when the pause began.
        touch = 0f
    }

    /** Advances the game by [dt] seconds. Call once per frame. */
    fun update(dt: Float) {
        if (!initialized || paused) return
        frame++
        phaseTime += dt
        when (phase) {
            Phase.Ready, Phase.Running -> simulate(dt)
            Phase.Exploding -> {
                val fade = (1f - phaseTime / ExplosionLightDuration).coerceIn(0f, 1f)
                flashLight = fade * fade
                if (phaseTime >= ExplosionDuration) {
                    phase = Phase.GameOver
                    phaseTime = 0f
                }
            }
            Phase.GameOver -> Unit
        }
        updateEffects(dt)
    }

    private fun startRun() {
        phase = Phase.Running
        phaseTime = 0f
    }

    // ---------------------------------------------------------------- simulation

    private fun simulate(dt: Float) {
        val steps = max(1, ceil(dt / Tuning.MaxStep).toInt())
        val h = dt / steps
        repeat(steps) { step(h) }
        if (phase == Phase.Exploding) return

        for (i in planks.indices) planks[i].update(dt)
        extendLevel()

        if (squash > 0f) squash = (squash - dt / SquashDuration).coerceAtLeast(0f)
        if (pulse > 0f) pulse = (pulse - dt / PulseDuration).coerceAtLeast(0f)

        if (phase == Phase.Running) {
            // Scroll the world once the orb climbs past the anchor line, and never scroll back.
            val anchor = screenHeight * Tuning.CameraAnchor
            if (orbY - cameraY < anchor) cameraY = orbY - anchor
            if (orbY < peakY) {
                peakY = orbY
                score = ((startOrbY - peakY) / meter).toInt()
            }
        }
    }

    /** One physics step of [dt] seconds, using semi-implicit Euler integration. */
    private fun step(dt: Float) {
        val steer = if (phase == Phase.Running) (tilt + touch).coerceIn(-1f, 1f) else 0f
        vx += (steer * tiltAccel - Tuning.AirDrag * vx) * dt
        vy += gravity * dt

        val previousBottom = orbY + orbRadius
        orbX += vx * dt
        orbY += vy * dt
        recordTrail(dt)

        // Rails on both sides: rebound with a little energy loss.
        val leftWall = railWidth + orbRadius
        val rightWall = screenWidth - railWidth - orbRadius
        if (orbX < leftWall) {
            orbX = leftWall
            if (vx < 0f) {
                if (-vx > railImpactSpeed) sound.rail(pan())
                vx = -vx * Tuning.WallRestitution
            }
        } else if (orbX > rightWall) {
            orbX = rightWall
            if (vx > 0f) {
                if (vx > railImpactSpeed) sound.rail(pan())
                vx = -vx * Tuning.WallRestitution
            }
        }

        // Planks are one-way: the orb passes up through them and lands only while falling.
        if (vy > 0f) {
            val bottom = orbY + orbRadius
            val reach = orbRadius * 0.55f
            for (i in planks.indices) {
                val plank = planks[i]
                if (previousBottom <= plank.top + 0.5f && bottom >= plank.top &&
                    orbX >= plank.x - reach && orbX <= plank.x + plank.width + reach
                ) {
                    land(plank)
                    break
                }
            }
        }

        if (phase == Phase.Running && orbY >= cameraY + screenHeight - orbRadius * 0.25f) {
            explode()
        }
    }

    private fun land(plank: Plank) {
        val impact = vy
        orbY = plank.top - orbRadius
        vy = -when {
            phase == Phase.Ready -> idleJumpSpeed
            plank.kind == PlankKind.Boost -> boostSpeed
            else -> jumpSpeed
        }
        squash = 1f
        pulse = 1f
        plank.hit((orbX - plank.x).coerceIn(0f, plank.width), impact)
        bounces++
        sound.bounce(plank.kind, bounces, pan())
        spawnSparks(orbX, plank.top, impact, plank.kind)
        if (plank.kind == PlankKind.Fragile) shatter(plank)
    }

    private fun explode() {
        phase = Phase.Exploding
        phaseTime = 0f
        orbVisible = false
        flashX = orbX
        flashY = orbY
        flashLight = 1f
        shake = 1f
        shock = 1f
        spawnExplosion(orbX, orbY)
        sound.explode(pan())
        if (score > best) {
            best = score
            newBest = true
            store.best = score
        }
    }

    /** Stereo position of the orb, in -1..1. */
    private fun pan(): Float = ((orbX / screenWidth) * 2f - 1f).coerceIn(-0.8f, 0.8f)

    // ---------------------------------------------------------------- level

    private fun resetLevel() {
        planks.clear()
        particles.clear()
        trail.clear()
        cameraY = 0f
        score = 0
        newBest = false
        flashLight = 0f
        shake = 0f
        shock = 0f
        squash = 0f
        pulse = 0f
        orbVisible = true
        phase = Phase.Ready
        phaseTime = 0f
        vx = 0f
        vy = 0f
        bounces = 0

        // A wide plank near the bottom of the screen for the orb to start bouncing on.
        startTop = screenHeight - Tuning.StartPlankOffsetDp * px
        val startWidth = min(screenWidth - 2f * railWidth - 48f * px, 300f * px)
        planks += Plank(nextId++, PlankKind.Steel, startWidth, startTop, (screenWidth - startWidth) / 2f)

        orbX = screenWidth / 2f
        orbY = startTop - orbRadius - 36f * px
        startOrbY = orbY
        peakY = orbY
        highestTop = startTop
        lastMainCenterX = screenWidth / 2f
        extendLevel()
    }

    /** Keeps planks generated a screen above the camera, and drops the ones left far below. */
    private fun extendLevel() {
        val ceiling = cameraY - screenHeight * 1.3f
        while (highestTop > ceiling) addRow()
        val floor = cameraY + screenHeight * 1.35f
        if (planks.isNotEmpty() && planks[0].top > floor) {
            planks.removeAll { it.top > floor }
        }
    }

    /**
     * Adds the next plank on the main path, always within reach of the previous one, and sometimes
     * a second plank beside it that is not needed.
     */
    private fun addRow() {
        val meters = (startTop - highestTop) / meter
        val difficulty = (meters / 450f).coerceIn(0f, 1f)

        // The gap never exceeds about three quarters of the jump height, so every plank is
        // reachable, and it widens as the player climbs.
        val gapMin = lerp(96f, 128f, difficulty) * px
        val gapMax = lerp(170f, 264f, difficulty) * px
        val top = highestTop - (gapMin + random.nextFloat() * (gapMax - gapMin))

        val kind = pickKind(meters, difficulty)
        val width = plankWidth(kind)
        val margin = railWidth + 14f * px
        val minCenter = margin + width / 2f
        val maxCenter = screenWidth - margin - width / 2f
        val reach = screenWidth * 0.56f
        val distance = (0.25f + 0.75f * random.nextFloat()) * reach
        var direction = if (random.nextBoolean()) 1f else -1f
        var center = lastMainCenterX + direction * distance
        if (center < minCenter || center > maxCenter) {
            direction = -direction
            center = lastMainCenterX + direction * distance
        }
        center = center.coerceIn(minCenter, maxCenter)

        val travel = if (kind == PlankKind.Moving) (34f + random.nextFloat() * 56f) * px else 0f
        val originX = (center - width / 2f)
            .coerceIn(minCenter - width / 2f + travel, maxCenter - width / 2f - travel)
        planks += Plank(
            id = nextId++,
            kind = kind,
            width = width,
            top = top,
            initialX = originX,
            originX = originX,
            travel = travel,
            speed = 1.3f + random.nextFloat() * 1.3f,
            phase = random.nextFloat() * 2f * PI.toFloat(),
        )
        lastMainCenterX = center
        highestTop = top

        if (random.nextFloat() < 0.3f) {
            val extraWidth = plankWidth(PlankKind.Steel)
            val side = if (center < screenWidth / 2f) 1f else -1f
            val extraCenter =
                center + side * (width / 2f + extraWidth / 2f + (40f + random.nextFloat() * 120f) * px)
            val extraMin = margin + extraWidth / 2f
            val extraMax = screenWidth - margin - extraWidth / 2f
            if (extraCenter in extraMin..extraMax) {
                val extraKind =
                    if (random.nextFloat() < 0.35f) PlankKind.Fragile else PlankKind.Steel
                planks += Plank(
                    id = nextId++,
                    kind = extraKind,
                    width = extraWidth,
                    top = top + (random.nextFloat() - 0.5f) * 28f * px,
                    initialX = extraCenter - extraWidth / 2f,
                )
            }
        }
    }

    private fun pickKind(meters: Float, difficulty: Float): PlankKind {
        val boostChance = if (meters > 25f) 0.05f + 0.03f * difficulty else 0f
        val movingChance = if (meters > 40f) 0.10f + 0.20f * difficulty else 0f
        val fragileChance = if (meters > 70f) 0.08f + 0.17f * difficulty else 0f
        val roll = random.nextFloat()
        return when {
            roll < boostChance -> PlankKind.Boost
            roll < boostChance + movingChance -> PlankKind.Moving
            roll < boostChance + movingChance + fragileChance -> PlankKind.Fragile
            else -> PlankKind.Steel
        }
    }

    private fun plankWidth(kind: PlankKind): Float = when (kind) {
        PlankKind.Steel -> (92f + random.nextFloat() * 40f) * px
        PlankKind.Moving -> (80f + random.nextFloat() * 20f) * px
        PlankKind.Fragile -> (76f + random.nextFloat() * 24f) * px
        PlankKind.Boost -> (68f + random.nextFloat() * 16f) * px
    }

    // ---------------------------------------------------------------- effects

    private fun updateEffects(dt: Float) {
        if (shake > 0f) shake = (shake - dt / ShakeDuration).coerceAtLeast(0f)
        if (shock > 0f) shock = (shock - dt / ShockDuration).coerceAtLeast(0f)

        var i = 0
        while (i < particles.size) {
            val particle = particles[i]
            particle.life -= dt
            if (particle.life <= 0f) {
                particles.removeAt(i)
                continue
            }
            particle.vy += particle.gravity * dt
            particle.x += particle.vx * dt
            particle.y += particle.vy * dt
            i++
        }
    }

    /**
     * Drops a breadcrumb behind the orb at a fixed rate, so the trail has the same length and
     * smoothness at any refresh rate.
     */
    private fun recordTrail(dt: Float) {
        if (!orbVisible) {
            if (trail.isNotEmpty()) trail.clear()
            return
        }
        trailClock += dt
        if (trailClock < TrailInterval) return
        trailClock %= TrailInterval
        trail.addLast(orbX)
        trail.addLast(orbY)
        while (trail.size > TrailLength * 2) {
            trail.removeFirst()
            trail.removeFirst()
        }
    }

    private fun spawnSparks(x: Float, y: Float, impact: Float, kind: PlankKind) {
        val count = if (kind == PlankKind.Boost) 22 else 12
        val energy = impact / jumpSpeed
        repeat(count) {
            val angle = -PI.toFloat() / 2f + (random.nextFloat() - 0.5f) * 2.2f
            val speed = (180f + random.nextFloat() * 620f) * px * energy
            val life = 0.25f + random.nextFloat() * 0.45f
            particles += Particle(
                x = x + (random.nextFloat() - 0.5f) * orbRadius,
                y = y,
                vx = cos(angle) * speed,
                vy = sin(angle) * speed,
                life = life,
                maxLife = life,
                radius = (1.2f + random.nextFloat() * 1.8f) * px,
                color = SparkColors.random(random),
                gravity = gravity * 0.55f,
            )
        }
    }

    private fun shatter(plank: Plank) {
        planks.remove(plank)
        repeat(12) {
            val life = 0.5f + random.nextFloat() * 0.4f
            particles += Particle(
                x = plank.x + random.nextFloat() * plank.width,
                y = plank.top + plankHeight / 2f,
                vx = (random.nextFloat() - 0.5f) * 260f * px,
                vy = (40f + random.nextFloat() * 220f) * px,
                life = life,
                maxLife = life,
                radius = (1.6f + random.nextFloat() * 2.2f) * px,
                color = DebrisColors.random(random),
                gravity = gravity * 0.8f,
            )
        }
    }

    private fun spawnExplosion(x: Float, y: Float) {
        repeat(70) {
            val angle = random.nextFloat() * 2f * PI.toFloat()
            val speed = (220f + random.nextFloat() * 1500f) * px
            val life = 0.5f + random.nextFloat() * 0.9f
            particles += Particle(
                x = x,
                y = y,
                vx = cos(angle) * speed,
                vy = sin(angle) * speed - 320f * px,
                life = life,
                maxLife = life,
                radius = (1.4f + random.nextFloat() * 3.4f) * px,
                color = SparkColors.random(random),
                gravity = gravity * 0.5f,
            )
        }
        // A few heavier fragments of the orb itself.
        repeat(10) {
            val angle = -PI.toFloat() * (0.1f + 0.8f * random.nextFloat())
            val speed = (380f + random.nextFloat() * 900f) * px
            val life = 0.7f + random.nextFloat() * 0.6f
            particles += Particle(
                x = x,
                y = y,
                vx = cos(angle) * speed,
                vy = sin(angle) * speed,
                life = life,
                maxLife = life,
                radius = (5f + random.nextFloat() * 4f) * px,
                color = SparkColors.random(random),
                gravity = gravity * 0.9f,
            )
        }
    }
}

private const val FlashDuration = 0.3f
private const val SquashDuration = 0.14f
private const val PulseDuration = 0.24f
private const val ShakeDuration = 0.55f
private const val ShockDuration = 0.6f
private const val ExplosionDuration = 1.5f
private const val ExplosionLightDuration = 0.95f
private const val RetryDelay = 0.45f
private const val TrailLength = 28
private const val TrailInterval = 1f / 120f

// The plank sag is a damped spring: stiffness in 1/s², damping in 1/s, and the fraction of the
// impact speed that becomes the initial push.
private const val SpringStiffness = 520f
private const val SpringDamping = 26f
private const val SagKick = 0.17f

private val SparkColors =
    listOf(Color(0xFFFFFFFF), Color(0xFFFFE6B0), Color(0xFFFFBE5C), Color(0xFFFF8F3D))
private val DebrisColors = listOf(Color(0xFFB98A6A), Color(0xFF8E6A55), Color(0xFFD9A37A))

private fun lerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction
