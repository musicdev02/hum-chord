package com.musicdev02.humchord

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.musicdev02.humchord.di.AppContainer
import com.musicdev02.humchord.ui.HumChordApp
import com.musicdev02.humchord.ui.HumChordViewModel
import com.musicdev02.humchord.ui.theme.HumChordTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = AppContainer(applicationContext)
        setContent {
            HumChordTheme {
                val vm: HumChordViewModel = viewModel(factory = remember(container) { HumChordViewModel.factory(container) })
                HumChordApp(viewModel = vm)
            }
        }
    }
}
