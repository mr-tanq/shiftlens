package com.shiftlens

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.shiftlens.data.SettingsRepository
import com.shiftlens.service.AccessibilityStatus
import com.shiftlens.ui.ShiftLensApp
import com.shiftlens.ui.ShiftLensTheme

class MainActivity : ComponentActivity() {
    private val accessibilityOn = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = SettingsRepository.get(this)
        accessibilityOn.value = AccessibilityStatus.isEnabled(this)
        setContent {
            ShiftLensTheme {
                ShiftLensApp(repo = repo, accessibilityOn = accessibilityOn.value)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        accessibilityOn.value = AccessibilityStatus.isEnabled(this)
    }
}
