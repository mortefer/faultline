package com.mortefer.faultline

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.mortefer.faultline.ui.FaultlineApp
import com.mortefer.faultline.ui.theme.FaultlineTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FaultlineTheme {
                FaultlineApp()
            }
        }
    }
}
