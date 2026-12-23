# Glow Jump

A physics-based bouncing game for Android, written with Jetpack Compose and lit with the new
[`Modifier.illuminate`](https://developer.android.com/reference/kotlin/androidx/compose/ui/lighting/illuminate.modifier)
lighting API.

The screen is dark. A glowing orb bounces up a shaft of metal planks, and its light is the only
thing that reveals them. Tilt the phone to steer. Fall to the bottom and the orb shatters.

| Title | A bounce | The fall |
| --- | --- | --- |
| ![Title screen](docs/title.png) | ![The orb bouncing off a plank](docs/bounce.png) | ![The orb exploding](docs/explosion.png) |

## How it plays

- The orb bounces on its own. Every plank is one-way: the orb passes up through it and lands on it
  only while falling.
- **Tilt** the phone left or right to steer. Holding a finger on the left or right side of the
  screen steers too, for devices without a tilt sensor.
- **Tap** to start, and to play again after a game over.
- **Pause** with the button in the top-right corner. The game also pauses by itself when you
  leave the app mid-run.
- The camera follows the orb upward and never comes back down. Reaching the bottom of the screen
  ends the run.
- The score is the height climbed, in metres. The best score is kept between launches.

| Plank | Look | Behaviour |
| --- | --- | --- |
| Steel | Grey bar | Stays put |
| Moving | Teal bar | Slides from side to side |
| Fragile | Rusty bar | Breaks after one bounce |
| Boost | Gold bar | Launches the orb more than twice as high |

Special planks start appearing after 25 m and become more common as you climb.

## How the lighting works

Every surface is a black silhouette that is only visible where the orb's light reaches it.

- The orb is a `PointLight` whose position is anchored to the orb composable. The orb publishes its
  placement with `Modifier.lightAnchor`, and every lit surface positions its light with
  `LightPosition.Anchored` against that anchor, so neither side knows the other's coordinates.
- The wall is a flat lit sheet (`SurfaceGeometrySpec.flat`). Planks and the side rails are rounded
  bars (`SurfaceGeometrySpec.convex`), which gives them a bevel that catches a highlight on the
  side facing the orb.
- A plank that is struck gets a second, short-lived `PointLight` at the point of impact, and an
  explosion lights every surface at once.
- The lights are rebuilt inside the `illuminate` block on each draw, so the orb can move every
  frame without anything recomposing.

`Modifier.illuminate` needs Android 13 (API 33) or later. On older versions the game draws the same
surfaces with a radial gradient instead, so it stays playable; the app's `minSdk` is 26.

## Pausing

Pausing freezes the simulation where it stands. A full-screen overlay then blurs the frozen game
with [`Modifier.backdropBlur`](https://developer.android.com/reference/kotlin/androidx/compose/ui/draw/backdropBlur.modifier),
which blurs whatever was drawn behind it and leaves the overlay's own content sharp: the word
PAUSED and a button to resume. The blur eases in and out. It needs Android 12 (API 31) or later;
on older versions the overlay only dims the game.

## How the game works

- **Physics**: semi-implicit Euler integration, with every frame split into steps of at most
  1/120 s. Gravity is 2600 dp/s², a bounce launches the orb at 1350 dp/s (about 350 dp high), and
  tilt becomes a horizontal acceleration of up to 2400 dp/s² against air drag. The side rails
  rebound the orb with some energy loss. All constants live in `game/Tuning.kt`.
- **Level**: planks are generated a screen ahead of the camera. Each one on the main path is
  within reach of the last, so there is always a way up.
- **Rendering**: the frame loop advances the simulation once per frame and writes Compose snapshot
  state, which the UI reads from layout and draw lambdas. A frame costs layout and drawing only.
- **Sound**: every effect is synthesized at runtime and mixed on a dedicated audio thread, so the
  app ships no audio assets. A bounce is a short thump plus a ring built from the partials of a
  struck metal bar, pitched to a pentatonic scale so that a run of bounces plays as a melody.

## Project layout

```
app/src/main/java/com/example/glowjump/
  MainActivity.kt            Activity: edge-to-edge, keeps the screen on, owns the sound engine
  game/
    GameWorld.kt             Simulation: physics, level generation, scoring, effects
    Tuning.kt                Gameplay constants
    Tilt.kt                  Tilt sensor, read as a steering value in -1..1
    ScoreStore.kt            Best score in SharedPreferences
  audio/
    SoundEngine.kt           Sound synthesis and mixing
  ui/
    GameScreen.kt            The screen: lit surfaces, orb, effects, HUD, input
    Lighting.kt              Lights, materials and surface geometry
    Effects.kt               Orb, trail, sparks and shockwave
```

## Building

Requirements:

- JDK 17 or later
- Android SDK with platform 37.2 (`compileSdk = 37`, `compileSdkMinor = 2`)
- Android Gradle plugin 9.4.1 and Gradle 9.8 (the wrapper pins Gradle)

`Modifier.illuminate` is in `androidx.compose.ui.lighting`, which ships from Compose UI
1.14.0-alpha01, and `Modifier.backdropBlur` from 1.14.0-alpha03. This project uses
1.14.0-alpha03, so it depends on the Compose artifacts directly rather than on a Bill of
Materials.

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

To play on a device, tilt it. To play on an emulator, hold the left or right side of the screen.
