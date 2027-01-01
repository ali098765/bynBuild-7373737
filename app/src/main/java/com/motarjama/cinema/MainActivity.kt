package com.motarjama.cinema

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.motarjama.cinema.data.CinemaSettings
import com.motarjama.cinema.ui.BrowserScreen
import com.motarjama.cinema.ui.CinemaPlayerScreen
import com.motarjama.cinema.ui.HomeScreen
import com.motarjama.cinema.ui.MediaLaunchRequest
import com.motarjama.cinema.ui.theme.MotarjamaCinemaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settings = CinemaSettings(applicationContext)

        setContent {
            MotarjamaCinemaTheme {
                var apiKey by remember { mutableStateOf(settings.getApiKey()) }
                var browserOpened by remember { mutableStateOf(false) }
                var activePlayerRequest by remember { mutableStateOf<MediaLaunchRequest?>(null) }

                if (!browserOpened) {
                    HomeScreen(
                        initialApiKey = apiKey,
                        onSaveApiKey = { newKey ->
                            apiKey = newKey
                            settings.saveApiKey(newKey)
                        },
                        onOpenBrowser = {
                            browserOpened = true
                        }
                    )
                } else {
                    // Keep BrowserScreen mounted behind CinemaPlayerScreen so Back never reloads google.com
                    Box(modifier = Modifier.fillMaxSize()) {
                        BrowserScreen(
                            initialUrl = settings.getLastUrl(),
                            isActive = activePlayerRequest == null,
                            onUrlChanged = { settings.saveLastUrl(it) },
                            onBackToHome = { browserOpened = false },
                            onLaunchPlayer = { req -> activePlayerRequest = req }
                        )

                        activePlayerRequest?.let { req ->
                            CinemaPlayerScreen(
                                request = req,
                                apiKey = apiKey,
                                onClose = { activePlayerRequest = null }
                            )
                        }
                    }
                }
            }
        }
    }
}
