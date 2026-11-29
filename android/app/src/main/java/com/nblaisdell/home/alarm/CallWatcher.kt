package com.nblaisdell.home.alarm

import android.content.Context
import android.media.AudioManager
import android.os.Build

/**
 * Tells the takeover to step aside during a phone call (HOME-75). The audio mode leaves NORMAL
 * while a call rings or is active, cellular or VoIP, and reading it needs no phone permission.
 * Android 12+ only; older versions never report a call.
 */
class CallWatcher(private val context: Context, private val onChange: (inCall: Boolean) -> Unit) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var listener: Any? = null // AudioManager.OnModeChangedListener, API 31+

    var inCall: Boolean = false
        private set

    fun start() {
        if (listener != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val l = AudioManager.OnModeChangedListener(::onMode)
        audioManager.addOnModeChangedListener(context.mainExecutor, l)
        listener = l
        onMode(audioManager.mode)
    }

    fun stop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (listener as? AudioManager.OnModeChangedListener)?.let(audioManager::removeOnModeChangedListener)
        }
        listener = null
        inCall = false
    }

    private fun onMode(mode: Int) {
        val now = mode != AudioManager.MODE_NORMAL
        if (now == inCall) return
        inCall = now
        EnforcementState.log(if (now) "Call detected (audio mode $mode)" else "Call ended")
        onChange(now)
    }
}
