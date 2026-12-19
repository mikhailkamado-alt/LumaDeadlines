package ru.luma.deadlines

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val model: DeadlinesModel by viewModels()
    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            model.refreshClock()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) route(intent)
        setContent {
            // The sheet has its own window. Its system bar icon colors follow LocalConfiguration.
            val configuration = LocalConfiguration.current
            val night = remember(configuration) {
                Configuration(configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                }
            }
            CompositionLocalProvider(LocalConfiguration provides night, LocalContentColor provides Bright) {
                MaterialTheme(colorScheme = NightColors) { DeadlinesScreen(model) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    private fun route(intent: Intent) {
        when (intent.action) {
            EDIT -> model.edit(intent.getLongExtra("id", -1))
            ADD -> { model.go(Page.ACTIVE); model.open() }
            HOME -> { model.close(); model.go(Page.ACTIVE) }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, clockReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onResume() {
        super.onResume()
        model.refreshClock()
        lifecycleScope.launch(Dispatchers.IO) { Planner.sync(applicationContext) }
    }

    override fun onStop() {
        unregisterReceiver(clockReceiver)
        super.onStop()
    }
}

private val NightColors = darkColorScheme(
    background = Color.Black, onBackground = Bright, surface = Color(0xFF0C0C0C),
    surfaceContainerHigh = Color(0xFF1C1C1D), onSurface = Bright, onSurfaceVariant = Quiet,
    primary = Bright, onPrimary = Color.Black, secondary = Bright, error = Red,
    outline = Color(0xFF737378), scrim = Color.Black
)
