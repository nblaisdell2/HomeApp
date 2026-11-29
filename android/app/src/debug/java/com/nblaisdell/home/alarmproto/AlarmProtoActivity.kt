package com.nblaisdell.home.alarmproto

import android.app.KeyguardManager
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
import com.nblaisdell.home.alarmproto.AlarmProto.Phase
import com.nblaisdell.home.ui.theme.HomeTheme

/**
 * The alarm screen the full-screen intent opens over the lock screen (the manifest sets
 * showWhenLocked / turnScreenOn). Closes itself once the alarm is dismissed.
 */
class AlarmProtoActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this) { AlarmProto.log("Back swallowed by the alarm activity") }
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        AlarmProto.log("Alarm activity opened (locked: $locked)")

        setContent {
            HomeTheme {
                val state by AlarmProto.state.collectAsStateWithLifecycle()
                LaunchedEffect(state.phase) {
                    if (state.phase == Phase.Idle || state.phase == Phase.Scheduled) finish()
                }
                AlarmProtoScreen(
                    state = state,
                    onSilence = { send(AlarmProtoService.ACTION_SILENCE) },
                    onDismiss = { send(AlarmProtoService.ACTION_DISMISS) },
                    onEmergencyCall = { send(AlarmProtoService.ACTION_EMERGENCY) },
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) AlarmProto.log("Alarm activity left the screen")
    }

    private fun send(action: String) {
        startService(AlarmProtoService.intent(this, action))
    }
}
