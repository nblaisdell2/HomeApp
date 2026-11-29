package com.nblaisdell.home.alarmproto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Fired by the `setAlarmClock()` alarm; an exact alarm may start a foreground service. */
class AlarmProtoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AlarmProto.log("Alarm fired")
        ContextCompat.startForegroundService(
            context,
            AlarmProtoService.intent(context, AlarmProtoService.ACTION_FIRE),
        )
    }
}
