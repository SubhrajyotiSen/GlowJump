package com.example.glowjump

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.example.glowjump.audio.SoundEngine
import com.example.glowjump.game.GameWorld
import com.example.glowjump.game.ScoreStore
import com.example.glowjump.game.rememberTiltInput
import com.example.glowjump.ui.GameScreen

class MainActivity : ComponentActivity() {

    private val sound = SoundEngine()
    private var world: GameWorld? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            val context = LocalContext.current
            val density = LocalDensity.current
            val game = remember {
                GameWorld(density = density, sound = sound, store = ScoreStore(context))
            }
            DisposableEffect(game) {
                world = game
                onDispose { world = null }
            }
            GameScreen(world = game, tilt = rememberTiltInput())
        }
    }

    override fun onResume() {
        super.onResume()
        sound.start()
    }

    override fun onPause() {
        // Leaving the app freezes a run in progress, so it is waiting when the player returns.
        world?.pause()
        sound.stop()
        super.onPause()
    }

    override fun onDestroy() {
        sound.release()
        super.onDestroy()
    }
}
