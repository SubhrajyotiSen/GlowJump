package com.example.glowjump.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.lighting.IlluminationScope
import androidx.compose.ui.lighting.Light
import androidx.compose.ui.lighting.LightAnchorState
import androidx.compose.ui.lighting.LightPosition
import androidx.compose.ui.lighting.PointLight
import androidx.compose.ui.lighting.SurfaceGeometrySpec
import androidx.compose.ui.lighting.SurfaceMaterial
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.example.glowjump.game.GameWorld
import com.example.glowjump.game.Plank
import com.example.glowjump.game.PlankKind

private val OrbLightColor = Color(0xFFFFE6BC)
private val ImpactLightColor = Color(0xFFFFF4DC)
private val ExplosionLightColor = Color(0xFFFFC27A)

private val OrbLightElevation = 64.dp
private val OrbLightRadius = 600.dp
private const val OrbLightIntensity = 1.4f

/** How a surface reflects light, plus the flat colour that stands in for it without lighting. */
internal class SurfaceStyle(val material: SurfaceMaterial, val fallback: Color)

private fun metal(diffuse: Color, shininess: Float): SurfaceMaterial =
    SurfaceMaterial.diffuse(diffuse)
        .specular(Color.White, shininess)
        .fresnel(reflectivity = 0.4f, intensity = 0.5f)

internal val SteelStyle = SurfaceStyle(metal(Color(0xFFAEBBCB), 30f), Color(0xFF7C8794))
internal val MovingStyle = SurfaceStyle(metal(Color(0xFF7FD1C4), 34f), Color(0xFF5C9A90))
internal val FragileStyle = SurfaceStyle(metal(Color(0xFF8A6F62), 12f), Color(0xFF64524A))
internal val BoostStyle = SurfaceStyle(metal(Color(0xFFE8C36A), 48f), Color(0xFFA88C4A))
internal val RailStyle = SurfaceStyle(metal(Color(0xFF7E8896), 30f), Color(0xFF59616C))
internal val WallStyle = SurfaceStyle(SurfaceMaterial.diffuse(Color(0xFF3A3F4A)), Color(0xFF1B1D23))

internal val PlankKind.style: SurfaceStyle
    get() = when (this) {
        PlankKind.Steel -> SteelStyle
        PlankKind.Moving -> MovingStyle
        PlankKind.Fragile -> FragileStyle
        PlankKind.Boost -> BoostStyle
    }

/** A rounded bar: the bevel wraps the whole outline. */
internal val Capsule: Shape = RoundedCornerShape(percent = 50)
internal val PlankGeometry =
    SurfaceGeometrySpec.convex(Capsule, thickness = 8.dp, bevelWidth = 7.dp)
internal val RailGeometry =
    SurfaceGeometrySpec.convex(Capsule, thickness = 10.dp, bevelWidth = 3.5.dp)
internal val WallGeometry = SurfaceGeometrySpec.flat(RectangleShape, thickness = 0.dp)

/**
 * The lights of the game, and where they sit.
 *
 * The orb is the main light. Its position is not a number the game tracks but an anchor: the orb
 * composable publishes its placement to [anchor] with `Modifier.lightAnchor`, and every surface
 * lights itself with a [PointLight] positioned against that anchor. Each plank also gets a short
 * flash at the point where it was struck, and an explosion lights everything for a moment.
 *
 * The light lists are rebuilt on every draw, inside the `illuminate` block, so reading the world's
 * state there only redraws the surfaces; nothing recomposes while the orb moves.
 */
internal class LightRig(
    private val world: GameWorld,
    val anchor: LightAnchorState,
    private val density: Density,
) {
    /** False on platforms without lighting support (Android 12 and older). */
    val lighting: Boolean = IlluminationScope.isSupported()

    /** How far the orb's light carries, in pixels. Used by the fallback rendering. */
    val fallbackRadius: Float = with(density) { OrbLightRadius.toPx() }

    private val orbPosition = with(density) {
        LightPosition.Anchored(anchor, DpOffset(world.orbRadius.toDp(), world.orbRadius.toDp()))
    }
    private val steadyOrbLight = PointLight(
        color = OrbLightColor,
        position = orbPosition,
        elevation = OrbLightElevation,
        falloffRadius = OrbLightRadius,
        intensity = OrbLightIntensity,
    )

    /** The lights every surface receives: the orb, and the explosion that replaces it. */
    fun sceneLights(): List<Light> {
        val lights = ArrayList<Light>(2)
        if (world.orbVisible) lights += orbLight(world.pulse)
        if (world.flashLight > 0f) lights += explosionLight()
        return lights
    }

    /** The lights one plank receives: the scene lights plus its own impact flash. */
    fun plankLights(plank: Plank): List<Light> {
        val lights = ArrayList<Light>(3)
        if (world.orbVisible) lights += orbLight(world.pulse)
        val flash = plank.flash
        if (flash > 0f) {
            lights += PointLight(
                color = ImpactLightColor,
                position = LightPosition.Local(
                    DpOffset(with(density) { plank.flashX.toDp() }, 0.dp),
                ),
                elevation = 20.dp,
                falloffRadius = 130.dp,
                intensity = 2.4f * flash,
            )
        }
        if (world.flashLight > 0f) lights += explosionLight()
        return lights
    }

    /** The orb's light, flaring briefly after each bounce. */
    private fun orbLight(pulse: Float): PointLight =
        if (pulse <= 0f) {
            steadyOrbLight
        } else {
            PointLight(
                color = OrbLightColor,
                position = orbPosition,
                elevation = OrbLightElevation,
                falloffRadius = OrbLightRadius,
                intensity = OrbLightIntensity * (1f + 0.5f * pulse),
            )
        }

    /** A blast of light at the bottom of the screen, fixed against the root of the composition. */
    private fun explosionLight(): PointLight = PointLight(
        color = ExplosionLightColor,
        position = LightPosition.Global(
            DpOffset(
                x = with(density) { world.flashX.toDp() },
                y = with(density) { (world.flashY - world.cameraY).toDp() },
            ),
        ),
        elevation = 150.dp,
        falloffRadius = 1200.dp,
        intensity = 3f * world.flashLight,
    )
}
