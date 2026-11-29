package com.nblaisdell.home.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler

/**
 * The alarm's sound and its hold on audio focus (HOME-27, HOME-87).
 *
 * Focus is held for the whole active alarm (ringing and silenced), so music, podcasts and videos
 * pause; it's transient, so most players resume by themselves after Dismiss. If another app
 * grabs it, it's taken back a second later unless [mayTakeFocus] says no (during a call).
 * The sound plays on the alarm stream, so it gets through Do Not Disturb.
 */
class AlarmSound(
    private val context: Context,
    private val handler: Handler,
    private val mayTakeFocus: () -> Boolean,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var hasFocus = false
    private val retake = Runnable { takeFocus() }

    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(ATTRIBUTES)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(::onFocusChange, handler)
            .build()
    }

    fun takeFocus() {
        if (hasFocus || !mayTakeFocus()) return
        val result = audioManager.requestAudioFocus(focusRequest)
        hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        EnforcementState.log(if (hasFocus) "Audio focus taken (other media pauses)" else "Audio focus not granted ($result)")
    }

    fun releaseFocus() {
        handler.removeCallbacks(retake)
        if (hasFocus) audioManager.abandonAudioFocusRequest(focusRequest)
        hasFocus = false
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> hasFocus = true
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                hasFocus = false
                EnforcementState.log("Lost audio focus ($change)")
                handler.removeCallbacks(retake)
                handler.postDelayed(retake, RETAKE_MS)
            }
        }
    }

    /** Starts the looping alarm sound. Preparing takes about a second, so show the takeover first. */
    fun start() {
        if (player != null) return
        val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = try {
            MediaPlayer().apply {
                setAudioAttributes(ATTRIBUTES)
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            EnforcementState.log("Couldn't play the alarm sound: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
    }

    fun release() {
        releaseFocus()
        stop()
    }

    private companion object {
        const val RETAKE_MS = 1_000L
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
