package com.example.glowjump.game

/**
 * Gameplay constants.
 *
 * Lengths are in dp and speeds in dp per second, so the game feels the same on every screen
 * density. [GameWorld] scales them to pixels once, when it is created.
 */
internal object Tuning {
    /** Downward acceleration. */
    const val GravityDp = 2600f

    /** Launch speed of a normal bounce: the orb rises about 350 dp. */
    const val JumpSpeedDp = 1350f

    /** Launch speed while the orb idles on the start plank before the first tap. */
    const val IdleJumpSpeedDp = 980f

    /** Launch speed off a boost plank: about 800 dp. */
    const val BoostSpeedDp = 2050f

    /** Horizontal acceleration at full tilt. */
    const val TiltAccelDp = 2400f

    /** Horizontal air drag, in 1/s. It caps the sideways speed at `TiltAccelDp / AirDrag`. */
    const val AirDrag = 4.2f

    /** Fraction of the sideways speed kept when the orb rebounds off a rail. */
    const val WallRestitution = 0.5f

    /** Longest physics step. Frames are split into steps of at most this length. */
    const val MaxStep = 1f / 120f

    const val OrbRadiusDp = 20f
    const val PlankHeightDp = 14f
    const val RailWidthDp = 7f

    /** Height of the start plank above the bottom edge of the screen. */
    const val StartPlankOffsetDp = 112f

    /** The camera scrolls once the orb climbs above this fraction of the screen height. */
    const val CameraAnchor = 0.44f

    /** Score is height climbed, in meters. */
    const val DpPerMeter = 24f

    /** Tilt angles smaller than this are ignored, so a phone held slightly askew steers straight. */
    const val TiltDeadZoneDeg = 2.5f

    /** Tilt angle at which steering reaches full strength. */
    const val TiltFullDeflectionDeg = 30f
}
