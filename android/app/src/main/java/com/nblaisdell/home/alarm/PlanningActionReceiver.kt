package com.nblaisdell.home.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.nblaisdell.home.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Snooze 15 min on a block's start reminder (HOME-80): the reminder comes back in a quarter hour
 * on this device. The snooze is remembered in [PlanningPrefs] and [AlarmScheduler] moves the
 * to-do's reminder slot to it.
 */
@AndroidEntryPoint
class PlanningActionReceiver : BroadcastReceiver() {
    @Inject lateinit var prefs: PlanningPrefs
    @Inject lateinit var scheduler: AlarmScheduler
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SNOOZE) return
        val blockId = intent.getStringExtra(EXTRA_BLOCK_ID) ?: return
        EnforcementNotifications.cancelBlockStart(context, blockId)
        val pending = goAsync()
        scope.launch {
            try {
                prefs.snooze(blockId, System.currentTimeMillis() + SNOOZE_MS)
                scheduler.rescheduleAll(force = false)
                Log.i(TAG, "Snoozed block $blockId")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "PlanningActionReceiver"
        const val ACTION_SNOOZE = "com.nblaisdell.home.alarm.SNOOZE_BLOCK"
        const val EXTRA_BLOCK_ID = "blockId"
        const val SNOOZE_MS = 15 * 60_000L
    }
}
