package com.ohadapps.aven

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.ohadapps.aven.ui.AvenApp
import com.ohadapps.aven.ui.AvenAppState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val demo = intent?.getBooleanExtra("demo", false) ?: false
        val dark = intent?.getBooleanExtra("dark", false) ?: false
        val screen = intent?.getStringExtra("screen")
        setContent {
            val scope = rememberCoroutineScope()
            val appState = remember { AvenAppState(applicationContext, scope) }
            remember { appState.init(demo); true }
            AvenApp(appState, initialDark = dark, initialScreen = screen)
        }
    }
}
