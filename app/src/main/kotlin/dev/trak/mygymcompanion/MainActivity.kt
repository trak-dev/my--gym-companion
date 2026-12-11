package dev.trak.mygymcompanion

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import dev.trak.mygymcompanion.ui.GymApp
import dev.trak.mygymcompanion.ui.GymTheme

class MainActivity : ComponentActivity() {
    private val viewModel: GymViewModel by viewModels { GymViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GymTheme {
                GymApp(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // An app left open past midnight must roll over to the new day.
        viewModel.refreshToday()
    }
}
