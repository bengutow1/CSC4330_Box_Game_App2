package com.example.csc4330_app2

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import com.example.csc4330_app2.ui.theme.CSC4330_App2Theme

/**
 * Host activity for the bouncing box game.
 *
 * Wall Hits   -- every time the box bounces off any of the four edges.
 * Corner Hits -- when the box lands flush in one of the four corners. Worth points.
 * Points      -- 5 per corner hit; 20 buys a permanent speed upgrade.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The game screen is dark, so ask for light status/nav bar icons.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            CSC4330_App2Theme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = GameColors.Screen
                ) { innerPadding ->
                    BoxGameScreen(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}