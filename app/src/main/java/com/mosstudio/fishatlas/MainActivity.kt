package com.mosstudio.fishatlas

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.mosstudio.fishatlas.render.GraphicsQuality
import com.mosstudio.fishatlas.ui.FishAtlasApp
import com.mosstudio.fishatlas.ui.FishAtlasTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GraphicsQuality.init(this)
        enableEdgeToEdge()
        setContent {
            FishAtlasTheme {
                FishAtlasApp()
            }
        }
    }
}
