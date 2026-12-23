package com.example.glowjump.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.backdropBlur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.lighting.Light
import androidx.compose.ui.lighting.LightAnchorState
import androidx.compose.ui.lighting.SurfaceGeometrySpec
import androidx.compose.ui.lighting.illuminate
import androidx.compose.ui.lighting.lightAnchor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.glowjump.game.GameWorld
import com.example.glowjump.game.Phase
import com.example.glowjump.game.Plank
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/** A frame longer than this is treated as a pause, so the orb never teleports after one. */
private const val MaxFrameSeconds = 0.05f

/** How far the screen jolts at the start of an explosion, in dp. */
private const val ShakeReach = 12f

private val PanelHeight = 132.dp
private val PanelWidth = 196.dp
private val PanelSeam = 1.5.dp
private val SeamColor = Color.Black.copy(alpha = 0.5f)

/** How far the frozen game is blurred behind the pause overlay. */
private val PauseBlurRadius = 26.dp

/** Frosted grain over the blurred game, from 0 to 1. */
private const val PauseGrain = 0.25f

/**
 * How much the pause overlay darkens the game. It also marks the paused state on Android
 * versions that cannot blur.
 */
private const val PauseScrim = 0.35f

/**
 * The game screen.
 *
 * Nothing in here recomposes while the game runs. The frame loop advances [world] once per frame,
 * and every moving part reads the world from a layout or draw lambda, so a frame is only layout
 * and drawing.
 *
 * @param tilt steering from the device's tilt sensor, in -1..1.
 */
@Composable
fun GameScreen(world: GameWorld, tilt: State<Float>) {
    val density = LocalDensity.current
    val anchor = remember { LightAnchorState() }
    val rig = remember(world, anchor) { LightRig(world, anchor, density) }

    LaunchedEffect(world, tilt) {
        var previous = 0L
        while (true) {
            withFrameNanos { now ->
                val elapsed =
                    if (previous == 0L) 0f else ((now - previous) * 1e-9f).coerceAtMost(MaxFrameSeconds)
                previous = now
                world.tilt = tilt.value
                world.update(elapsed)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { world.resize(it.width.toFloat(), it.height.toFloat()) }
            // A tap starts or restarts a run. Holding a finger down steers as well, for devices
            // without a tilt sensor. The buttons consume their own presses, so they neither
            // start a run nor steer.
            .pointerInput(world) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    world.onTap()
                    world.touch = steer(down.position.x, size.width)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) break
                        world.touch = steer(change.position.x, size.width)
                    }
                    world.touch = 0f
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset {
                    val amount = world.shake
                    if (amount <= 0f) {
                        IntOffset.Zero
                    } else {
                        val reach = ShakeReach * world.px * amount
                        IntOffset(
                            (sin(world.frame * 2.1f) * reach).roundToInt(),
                            (cos(world.frame * 2.9f) * reach).roundToInt(),
                        )
                    }
                },
        ) {
            Wall(world, rig)
            world.planks.forEach { plank ->
                key(plank.id) { PlankView(plank, world, rig) }
            }
            Rails(world, rig)
            EffectsLayer(world)
        }
        if (world.orbVisible) OrbView(world, rig)
        Hud(world)
        PauseOverlay(world)
        if (world.phase == Phase.Running) {
            RoundButton(
                glyph = if (world.paused) Glyph.Play else Glyph.Pause,
                description = if (world.paused) "Resume" else "Pause",
                onClick = { world.togglePause() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(12.dp),
            )
        }
    }
}

/** Maps a touch position to a steering value in -1..1, with a dead zone around the centre. */
private fun steer(x: Float, width: Int): Float {
    if (width <= 0) return 0f
    val raw = (x / width) * 2f - 1f
    val deadZone = 0.2f
    val magnitude = abs(raw)
    return if (magnitude <= deadZone) 0f else sign(raw) * (magnitude - deadZone) / (1f - deadZone)
}

/**
 * A surface that is lit by the orb.
 *
 * With lighting support, the surface is shaded by `Modifier.illuminate`, which draws the content
 * (a black silhouette) and then the light the surface would reflect. Without it, a radial
 * gradient centred on the orb stands in for the same effect.
 *
 * @param origin where the surface's top-left corner is on screen, read at draw time. The fallback
 *   needs it to place the gradient; lighting positions itself from the layout.
 * @param lights the lights for this surface, rebuilt on every draw.
 * @param fillFallback paints the surface's shape with a brush, for platforms without lighting.
 */
@Composable
private fun LitSurface(
    world: GameWorld,
    rig: LightRig,
    style: SurfaceStyle,
    geometry: SurfaceGeometrySpec,
    shape: Shape,
    origin: () -> Offset,
    lights: () -> List<Light>,
    fillFallback: DrawScope.(Brush) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lit = if (rig.lighting) {
        Modifier
            .illuminate {
                this.lights = lights()
                surfaceMaterial = style.material
                surfaceGeometrySpec = geometry
            }
            .background(Color.Black, shape)
    } else {
        Modifier
            .background(Color.Black, shape)
            .drawBehind {
                val strength = if (world.orbVisible) 1f else world.flashLight
                if (strength <= 0f) return@drawBehind
                val source = if (world.orbVisible) {
                    Offset(world.orbX, world.orbY - world.cameraY)
                } else {
                    Offset(world.flashX, world.flashY - world.cameraY)
                }
                fillFallback(
                    Brush.radialGradient(
                        colorStops = FallbackFalloff
                            .map { (stop, falloff) ->
                                stop to style.fallback.copy(alpha = strength * falloff)
                            }
                            .toTypedArray(),
                        center = source - origin(),
                        radius = rig.fallbackRadius,
                    ),
                )
            }
    }
    Box(modifier.then(lit))
}

/** Fills the whole surface, for the wall. */
private val FillRectangle: DrawScope.(Brush) -> Unit = { drawRect(it) }

/** Fills the surface as a bar with fully rounded ends, for planks and rails. */
private val FillCapsule: DrawScope.(Brush) -> Unit = {
    drawRoundRect(it, cornerRadius = CornerRadius(size.height / 2f))
}

/**
 * Falloff of the fallback light: the same `(1 - distance / radius)²` curve the lighting shader
 * applies, sampled at a few distances.
 */
private val FallbackFalloff = listOf(
    0f to 1f,
    0.2f to 0.64f,
    0.4f to 0.36f,
    0.6f to 0.16f,
    0.8f to 0.04f,
    1f to 0f,
)

/** The wall behind everything: a dark sheet that only shows where the orb's light reaches. */
@Composable
private fun Wall(world: GameWorld, rig: LightRig) {
    LitSurface(
        world = world,
        rig = rig,
        style = WallStyle,
        geometry = WallGeometry,
        shape = RectangleShape,
        origin = { Offset.Zero },
        lights = rig::sceneLights,
        fillFallback = FillRectangle,
        modifier = Modifier.fillMaxSize(),
    )
    WallSeams(world)
}

/**
 * Seams between the wall's panels. They are black, so they are invisible in the dark and only
 * show up as shadow lines inside the pool of light, which gives the wall some texture and makes
 * the climb readable as movement.
 */
@Composable
private fun WallSeams(world: GameWorld) {
    Canvas(Modifier.fillMaxSize()) {
        val top = world.cameraY
        val rowHeight = PanelHeight.toPx()
        val columnWidth = PanelWidth.toPx()
        val stroke = PanelSeam.toPx()
        val firstRow = floor(top / rowHeight).toInt()
        val lastRow = firstRow + ceil(size.height / rowHeight).toInt() + 1
        for (row in firstRow..lastRow) {
            val y = row * rowHeight - top
            drawLine(SeamColor, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
            var x = if (row % 2 == 0) 0f else columnWidth / 2f
            while (x < size.width) {
                drawLine(SeamColor, Offset(x, y), Offset(x, y + rowHeight), strokeWidth = stroke)
                x += columnWidth
            }
        }
    }
}

@Composable
private fun PlankView(plank: Plank, world: GameWorld, rig: LightRig) {
    val density = LocalDensity.current
    LitSurface(
        world = world,
        rig = rig,
        style = plank.kind.style,
        geometry = PlankGeometry,
        shape = Capsule,
        origin = { Offset(plank.x, plank.top + plank.sag - world.cameraY) },
        lights = { rig.plankLights(plank) },
        fillFallback = FillCapsule,
        modifier = Modifier
            .offset {
                IntOffset(
                    plank.x.roundToInt(),
                    (plank.top + plank.sag - world.cameraY).roundToInt(),
                )
            }
            .size(
                width = with(density) { plank.width.toDp() },
                height = with(density) { world.plankHeight.toDp() },
            ),
    )
}

/** The two side rails the orb rebounds from. */
@Composable
private fun Rails(world: GameWorld, rig: LightRig) {
    val density = LocalDensity.current
    val width = with(density) { world.railWidth.toDp() }
    LitSurface(
        world = world,
        rig = rig,
        style = RailStyle,
        geometry = RailGeometry,
        shape = Capsule,
        origin = { Offset.Zero },
        lights = rig::sceneLights,
        fillFallback = FillCapsule,
        modifier = Modifier.width(width).fillMaxHeight(),
    )
    LitSurface(
        world = world,
        rig = rig,
        style = RailStyle,
        geometry = RailGeometry,
        shape = Capsule,
        origin = { Offset(world.screenWidth - world.railWidth, 0f) },
        lights = rig::sceneLights,
        fillFallback = FillCapsule,
        modifier = Modifier
            .offset { IntOffset((world.screenWidth - world.railWidth).roundToInt(), 0) }
            .width(width)
            .fillMaxHeight(),
    )
}

/** Sparks, shards, the orb's trail and the shockwave. */
@Composable
private fun EffectsLayer(world: GameWorld) {
    Canvas(Modifier.fillMaxSize()) {
        world.drawEffects(this, world.frame)
    }
}

/**
 * The orb. It publishes its position to the light rig with [lightAnchor], so every lit surface
 * treats the orb as its light source without either side knowing the other's coordinates.
 */
@Composable
private fun OrbView(world: GameWorld, rig: LightRig) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .offset {
                IntOffset(
                    (world.orbX - world.orbRadius).roundToInt(),
                    (world.orbY - world.cameraY - world.orbRadius).roundToInt(),
                )
            }
            .size(with(density) { world.orbRadius.toDp() * 2 })
            .lightAnchor(rig.anchor)
            .drawBehind { drawOrb(world) },
    )
}

/**
 * Covers the frozen game while it is paused.
 *
 * `Modifier.backdropBlur` blurs everything drawn before this overlay, and the overlay's own
 * content is drawn sharp on top. The blur eases in and out, so the overlay stays for a moment
 * after the game resumes. Where the platform cannot blur, the scrim alone marks the pause.
 */
@Composable
private fun PauseOverlay(world: GameWorld) {
    val radius by animateDpAsState(
        targetValue = if (world.paused) PauseBlurRadius else 0.dp,
        animationSpec = tween(durationMillis = 240),
    )
    if (radius <= 0.dp) return
    val fade = (radius / PauseBlurRadius).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .backdropBlur {
                blurRadiusSpec = BlurRadiusSpec.uniform(radius)
                grainIntensity = PauseGrain
            }
            .background(Color.Black.copy(alpha = PauseScrim * fade))
            // Swallow presses, so a finger that goes down on the overlay neither steers nor
            // counts as a tap when the game resumes.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (world.paused) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(text = "PAUSED", style = TitleStyle, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(32.dp))
                RoundButton(
                    glyph = Glyph.Play,
                    description = "Resume",
                    onClick = { world.resume() },
                    diameter = 76.dp,
                )
            }
        }
    }
}

private enum class Glyph { Pause, Play }

/** A round, translucent button showing [glyph]. */
@Composable
private fun RoundButton(
    glyph: Glyph,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 48.dp,
) {
    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(diameter * 0.42f)) {
            val color = Color.White.copy(alpha = 0.9f)
            if (glyph == Glyph.Play) {
                drawPath(
                    path = Path().apply {
                        moveTo(size.width * 0.2f, 0f)
                        lineTo(size.width, size.height * 0.5f)
                        lineTo(size.width * 0.2f, size.height)
                        close()
                    },
                    color = color,
                )
            } else {
                val bar = size.width * 0.3f
                val gap = size.width * 0.2f
                val left = (size.width - 2f * bar - gap) / 2f
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, 0f),
                    size = Size(bar, size.height),
                    cornerRadius = CornerRadius(bar * 0.25f),
                )
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left + bar + gap, 0f),
                    size = Size(bar, size.height),
                    cornerRadius = CornerRadius(bar * 0.25f),
                )
            }
        }
    }
}

@Composable
private fun Hud(world: GameWorld) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        when (world.phase) {
            Phase.Ready -> ReadyOverlay()
            Phase.Running, Phase.Exploding -> Scoreboard(world)
            Phase.GameOver -> GameOverOverlay(world)
        }
    }
}

@Composable
private fun Scoreboard(world: GameWorld) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(text = "${world.score} m", style = ScoreStyle, modifier = Modifier.fillMaxWidth())
        BasicText(text = "BEST ${world.best}", style = CaptionStyle, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ReadyOverlay() {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(0.2f))
        BasicText(text = "GLOW JUMP", style = TitleStyle, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        BasicText(
            text = "Tilt your phone to steer the orb",
            style = BodyStyle,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        BasicText(
            text = "or hold the left or right side of the screen",
            style = CaptionStyle,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.weight(1f))
        Prompt("TAP TO START")
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun GameOverOverlay(world: GameWorld) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(0.3f))
        BasicText(text = "SHATTERED", style = TitleStyle, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(18.dp))
        BasicText(text = "${world.score} m", style = ScoreStyle, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        BasicText(
            text = if (world.newBest) "NEW BEST" else "BEST ${world.best} M",
            style = CaptionStyle,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.weight(1f))
        Prompt("TAP TO PLAY AGAIN")
        Spacer(Modifier.height(28.dp))
    }
}

/** A line of text that breathes, to invite a tap. */
@Composable
private fun Prompt(text: String) {
    val transition = rememberInfiniteTransition()
    val alpha by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
    )
    BasicText(
        text = text,
        style = PromptStyle.copy(color = PromptStyle.color.copy(alpha = alpha)),
        modifier = Modifier.fillMaxWidth(),
    )
}

private val TitleStyle = TextStyle(
    color = Color.White.copy(alpha = 0.92f),
    fontSize = 44.sp,
    fontWeight = FontWeight.Light,
    letterSpacing = 10.sp,
    textAlign = TextAlign.Center,
)

private val BodyStyle = TextStyle(
    color = Color.White.copy(alpha = 0.55f),
    fontSize = 16.sp,
    letterSpacing = 0.5.sp,
    textAlign = TextAlign.Center,
)

private val PromptStyle = TextStyle(
    color = Color(0xFFFFD9A0),
    fontSize = 14.sp,
    fontWeight = FontWeight.Medium,
    letterSpacing = 4.sp,
    textAlign = TextAlign.Center,
)

private val ScoreStyle = TextStyle(
    color = Color.White.copy(alpha = 0.85f),
    fontSize = 40.sp,
    fontWeight = FontWeight.Light,
    letterSpacing = 2.sp,
    textAlign = TextAlign.Center,
)

private val CaptionStyle = TextStyle(
    color = Color.White.copy(alpha = 0.4f),
    fontSize = 11.sp,
    letterSpacing = 3.sp,
    textAlign = TextAlign.Center,
)
