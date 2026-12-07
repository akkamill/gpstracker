package com.example.gpstracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.gpstracker.data.settings.SettingsRepository
import com.example.gpstracker.data.telematics.TripRecordingService
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val settings: SettingsRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DriveMetricsApp() }

        // Background trip recording follows the "Car data" setting. Android only lets it start
        // while the app is on screen, so it is checked on every return to the app, which also
        // catches a location permission given in the system settings.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                settings.settings.map { it.carSource }.distinctUntilChanged().collect { source ->
                    TripRecordingService.sync(this@MainActivity, source)
                }
            }
        }
    }
}
