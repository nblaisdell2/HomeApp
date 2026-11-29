package com.nblaisdell.home.alarm

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nblaisdell.home.ui.theme.HomeTheme

/**
 * The alarm screen the full-screen intent opens over the lock screen (HOME-26; the manifest
 * sets showWhenLocked / turnScreenOn). Back does nothing, and it closes itself once no alarm is
 * active. Buttons go to [EnforcementService], which owns the alarm.
 */
class AlarmActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this) { }

        setContent {
            HomeTheme {
                val state by EnforcementState.state.collectAsStateWithLifecycle()
                LaunchedEffect(state.active) {
                    if (!state.active) finish()
                }
                EnforcementScreen(
                    state = state,
                    onSilence = { send(EnforcementService.ACTION_SILENCE) },
                    onDismiss = { send(EnforcementService.ACTION_DISMISS) },
                    onEmergencyCall = { send(EnforcementService.ACTION_EMERGENCY) },
                    onToggleStep = { todoId, stepId -> startService(EnforcementService.toggleStepIntent(this, todoId, stepId)) },
                    onComplete = { startService(EnforcementService.completeIntent(this, it)) },
                    onOverride = { startService(EnforcementService.overrideIntent(this, it)) },
                )
            }
        }
    }

    private fun send(action: String) {
        startService(EnforcementService.intent(this, action))
    }
}
