package com.harugon.autolyrics

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.autolyrics.ui.AppRoot
import com.harugon.autolyrics.ui.AppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        if (savedInstanceState == null) container.firebase.checkForUpdate()
        setContent {
            val settings by container.settings.collectAsStateWithLifecycle()
            AppTheme(settings.theme) { AppRoot(container) }
        }
    }
}
