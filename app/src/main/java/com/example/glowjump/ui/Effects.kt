package com.example.glowjump.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import com.example.glowjump.game.GameWorld
import kotlin.math.abs

private val HaloColor = Color(0xFFFFB65C)
private val OrbCoreColor = Color(0xFFFFE2A8)
private val OrbRimColor = Color(0xFFFF9A3D)
private val TrailColor = Color(0xFFFFB65C)
private val ShockColor = Color(0xFFFFD9A0)

/** How many orb radii the halo extends. */
private const val HaloReach = 3.8f

/** How far the shockwave expands, in dp. */
private const val ShockReach = 340f

/**
 * Draws the orb inside its own composable: a white-hot core, a warm body, and a halo of light.
 *
 * The body stretches with speed and squashes on impact. The halo is additive, so it brightens
 * whatever it overlaps.
 */
internal fun DrawScope.drawOrb(world: GameWorld) {
    val radius = world.orbRadius
    val c = center
    val stretch = (world.orbVelocityY / world.px / 1500f).coerceIn(-1f, 1f)
    val squash = world.squash
    val scaleX = 1f - 0.10f * abs(stretch) + 0.26f * squash
    val scaleY = 1f + 0.18f * abs(stretch) - 0.30f * squash

    withTransform({ scale(scaleX, scaleY, pivot = Offset(c.x, c.y + radius)) }) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to HaloColor.copy(alpha = 0.42f),
                0.3f to HaloColor.copy(alpha = 0.15f),
                1f to Color.Transparent,
                center = c,
                radius = radius * HaloReach,
            ),
            radius = radius * HaloReach,
            blendMode = BlendMode.Plus,
        )
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.White,
                0.5f to OrbCoreColor,
                1f to OrbRimColor,
                center = Offset(c.x - radius * 0.22f, c.y - radius * 0.28f),
                radius = radius * 1.35f,
            ),
            radius = radius,
        )
    }
}

/**
 * Draws everything that glows but is not a lit surface: the orb's trail, sparks and shards, and
 * the shockwave of an explosion.
 *
 * [tick] is the world's frame counter. Reading it here is what makes this layer redraw on every
 * frame, since the particles themselves are plain objects rather than snapshot state.
 */
internal fun GameWorld.drawEffects(scope: DrawScope, @Suppress("UNUSED_PARAMETER") tick: Int) {
    with(scope) {
        val top = cameraY

        if (orbVisible) {
            val count = trailCount
            for (i in 0 until count) {
                val fraction = (i + 1f) / (count + 1f)
                drawCircle(
                    color = TrailColor.copy(alpha = 0.1f * fraction * fraction),
                    radius = orbRadius * (0.2f + 0.62f * fraction),
                    center = Offset(trailX(i), trailY(i) - top),
                    blendMode = BlendMode.Plus,
                )
            }
        }

        for (particle in particles) {
            val fade = (particle.life / particle.maxLife).coerceIn(0f, 1f)
            drawCircle(
                color = particle.color.copy(alpha = fade),
                radius = particle.radius * (0.45f + 0.55f * fade),
                center = Offset(particle.x, particle.y - top),
                blendMode = BlendMode.Plus,
            )
        }

        val wave = shock
        if (wave > 0f) {
            val progress = 1f - wave
            val eased = 1f - (1f - progress) * (1f - progress)
            drawCircle(
                color = ShockColor.copy(alpha = 0.8f * wave),
                radius = orbRadius + eased * ShockReach * px,
                center = Offset(flashX, flashY - top),
                style = Stroke(width = (1f + 7f * wave) * px),
                blendMode = BlendMode.Plus,
            )
        }
    }
}
