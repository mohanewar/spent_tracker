package com.cardtrack

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.cardtrack.ui.CardTrackRoot
import com.cardtrack.ui.theme.CardTrackTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Finance data: keep it out of screenshots and the recent-apps preview by default.
        // On before the first frame; then kept in sync with the user's setting.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val settings = (application as CardTrackApp).container.settings
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.settings.collect { s ->
                    if (s.secureScreen) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            CardTrackTheme {
                CardTrackRoot()
            }
        }
    }
}
