package com.nblaisdell.home.alarmproto

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.nblaisdell.home.alarmproto.AlarmProto.Phase
import com.nblaisdell.home.ui.theme.HomeTheme

/**
 * Keeps the test alarm going: sound on the alarm stream, a full-screen-intent notification, and
 * (with "Display over other apps") a full-screen overlay window above every app. The overlay
 * steps aside during phone calls and for the emergency-call button.
 *
 * It is the lifecycle and saved-state owner of the overlay's [ComposeView], since a service
 * window has no activity to provide them.
 */
class AlarmProtoService : Service(), LifecycleOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }

    private var ringing = false
    private var overlay: View? = null
    private var player: MediaPlayer? = null
    private var inCall = false
    private var emergencyPaused = false
    private var modeListener: Any? = null // AudioManager.OnModeChangedListener (API 31+)

    /**
     * Held for the whole active alarm (ringing and silenced), so music, podcasts and videos
     * pause. Transient focus, so most players resume by themselves after Dismiss.
     */
    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarmAttributes)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(::onAudioFocusChange, handler)
            .build()
    }
    private var hasFocus = false
    private val retakeFocus = Runnable { takeAudioFocus() }

    private val endEmergencyPause = Runnable {
        emergencyPaused = false
        AlarmProto.log("Emergency pause over")
        refresh()
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_FIRE -> fire()
            ACTION_SILENCE -> silence()
            ACTION_DISMISS -> dismiss(force = false)
            ACTION_FORCE_STOP -> dismiss(force = true)
            ACTION_EMERGENCY -> emergencyCall()
            else -> if (!ringing) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        teardown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    private fun fire() {
        if (ringing) return
        ringing = true
        val delay = AlarmProto.state.value.dismissDelayMillis
        AlarmProto.update {
            it.copy(phase = Phase.Ringing, dismissAllowedAtElapsed = SystemClock.elapsedRealtime() + delay)
        }
        val type = startInForeground()
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        AlarmProto.log("Ringing. FGS type: $type. Locked: $locked, screen on: $screenOn. Dismiss locked for ${delay / 1000} s")
        if (delay > 0) handler.postDelayed(dismissUnlocked, delay)
        listenForCalls()
        refresh()
    }

    private val dismissUnlocked = Runnable {
        AlarmProto.log("Dismiss unlocked")
        // Re-post so the notification gains its Dismiss action.
        notificationManager.notify(NOTIFICATION_ID, buildNotification(silenced = AlarmProto.state.value.phase == Phase.Silenced))
    }

    /** Tries the exact-alarm FGS type first and records whether the platform accepted it. */
    private fun startInForeground(): String {
        val notification = buildNotification(silenced = false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification)
            return "manifest default (API ${Build.VERSION.SDK_INT})"
        }
        return try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            "systemExempted"
        } catch (e: Exception) {
            AlarmProto.log("systemExempted refused: ${e.javaClass.simpleName}: ${e.message}")
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            "mediaPlayback (fallback)"
        }
    }

    private fun silence() {
        if (AlarmProto.state.value.phase != Phase.Ringing) return
        AlarmProto.update { it.copy(phase = Phase.Silenced) }
        stopSound()
        notificationManager.notify(NOTIFICATION_ID, buildNotification(silenced = true))
        AlarmProto.log("Silenced; the alarm screen stays up")
    }

    /** [force] skips the dismiss delay; only the debug Stop button in Settings uses it. */
    private fun dismiss(force: Boolean) {
        if (!ringing) {
            stopSelf()
            return
        }
        val remaining = AlarmProto.dismissRemainingMillis(AlarmProto.state.value)
        if (!force && remaining > 0) {
            AlarmProto.log("Dismiss refused: ${(remaining + 999) / 1000} s left")
            return
        }
        AlarmProto.log(if (force) "Stopped from Settings" else "Dismissed")
        teardown()
        AlarmProto.update {
            it.copy(
                phase = Phase.Idle, firesAtMillis = null, dismissAllowedAtElapsed = null,
                overlayShown = false, overlayPausedReason = null,
            )
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Opens the dialer, then hides the overlay for a while (longer if a call starts). */
    private fun emergencyCall() {
        if (!ringing) return
        AlarmProto.log("Emergency call: opening the dialer")
        // Start the dialer while the overlay is still visible: a visible window is what allows
        // this background service to start an activity.
        try {
            startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            AlarmProto.log("Couldn't open the dialer: ${e.javaClass.simpleName}: ${e.message}")
        }
        emergencyPaused = true
        handler.removeCallbacks(endEmergencyPause)
        handler.postDelayed(endEmergencyPause, EMERGENCY_PAUSE_MILLIS)
        refresh()
    }

    /** Shows or hides the overlay and sound for the current call / emergency state. */
    private fun refresh() {
        if (!ringing) return
        val pausedFor = when {
            inCall -> "phone call"
            emergencyPaused -> "emergency dial"
            else -> null
        }
        AlarmProto.update { it.copy(overlayPausedReason = pausedFor) }
        if (pausedFor == null) {
            // Overlay first: preparing the sound takes about a second.
            showOverlay()
            takeAudioFocus()
            if (AlarmProto.state.value.phase == Phase.Ringing) startSound()
        } else {
            stopSound()
            hideOverlay("paused for $pausedFor")
            // Keep focus through the emergency pause; a call takes it anyway.
            if (!inCall) takeAudioFocus()
        }
    }

    private fun takeAudioFocus() {
        if (hasFocus || !ringing || inCall) return
        val result = audioManager.requestAudioFocus(focusRequest)
        hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        AlarmProto.log(if (hasFocus) "Audio focus taken (other media pauses)" else "Audio focus not granted (result $result)")
    }

    private fun onAudioFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> hasFocus = true
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                hasFocus = false
                AlarmProto.log("Lost audio focus ($change): something else started playing")
                // Take it back shortly, unless that something is a call.
                handler.removeCallbacks(retakeFocus)
                handler.postDelayed(retakeFocus, 1_000)
            }
        }
    }

    private fun releaseAudioFocus() {
        handler.removeCallbacks(retakeFocus)
        if (hasFocus) audioManager.abandonAudioFocusRequest(focusRequest)
        hasFocus = false
    }

    private fun listenForCalls() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            AlarmProto.log("Call detection needs Android 12+")
            return
        }
        // The audio mode leaves NORMAL while a call rings or is active (cellular or VoIP), and
        // reading it needs no phone permission.
        val listener = AudioManager.OnModeChangedListener { mode -> onAudioMode(mode) }
        audioManager.addOnModeChangedListener(mainExecutor, listener)
        modeListener = listener
        onAudioMode(audioManager.mode)
    }

    private fun onAudioMode(mode: Int) {
        val nowInCall = mode != AudioManager.MODE_NORMAL
        if (nowInCall == inCall) return
        inCall = nowInCall
        AlarmProto.log(if (inCall) "Call detected (audio mode $mode)" else "Call ended")
        refresh()
    }

    private fun showOverlay() {
        if (overlay != null) return
        if (!Settings.canDrawOverlays(this)) {
            AlarmProto.log("No overlay: \"Display over other apps\" isn't granted")
            return
        }
        val compose = ComposeView(this).apply {
            setContent {
                HomeTheme {
                    val state by AlarmProto.state.collectAsState()
                    AlarmProtoScreen(
                        state = state,
                        // Posted, so the overlay isn't removed from inside its own click handler.
                        onSilence = { handler.post(::silence) },
                        onDismiss = { handler.post { dismiss(force = false) } },
                        onEmergencyCall = { handler.post(::emergencyCall) },
                    )
                }
            }
        }
        val root = OverlayRoot(
            context = this,
            onBack = { AlarmProto.log("Back swallowed by the overlay") },
            onFocusChanged = { focused ->
                AlarmProto.log(if (focused) "Overlay has focus" else "Overlay lost focus (shade, dialog or other window on top)")
            },
        ).apply {
            setViewTreeLifecycleOwner(this@AlarmProtoService)
            setViewTreeSavedStateRegistryOwner(this@AlarmProtoService)
            addView(compose)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE,
        ).apply {
            title = "AlarmProtoOverlay"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Draw behind the status and navigation bars too, so no strip of the app
                // underneath shows at the bottom; the screen pads its content with the insets.
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            windowManager.addView(root, params)
            overlay = root
            AlarmProto.update { it.copy(overlayShown = true) }
            AlarmProto.log("Overlay shown")
        } catch (e: Exception) {
            AlarmProto.log("Overlay failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun hideOverlay(reason: String) {
        val view = overlay ?: return
        overlay = null
        runCatching { windowManager.removeViewImmediate(view) }
        AlarmProto.update { it.copy(overlayShown = false) }
        AlarmProto.log("Overlay hidden ($reason)")
    }

    private fun startSound() {
        if (player != null) return
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = try {
            MediaPlayer().apply {
                setAudioAttributes(alarmAttributes)
                setDataSource(this@AlarmProtoService, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            AlarmProto.log("Couldn't play the alarm sound: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun stopSound() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
    }

    private fun teardown() {
        releaseAudioFocus() // while `ringing` is still true, so no re-take is scheduled
        ringing = false
        handler.removeCallbacksAndMessages(null)
        stopSound()
        hideOverlay("alarm over")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (modeListener as? AudioManager.OnModeChangedListener)?.let { audioManager.removeOnModeChangedListener(it) }
        }
        modeListener = null
        inCall = false
        emergencyPaused = false
    }

    private fun buildNotification(silenced: Boolean): Notification {
        ensureChannel()
        val openAlarm = PendingIntent.getActivity(
            this, 10,
            Intent(this, AlarmProtoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(AlarmProto.TITLE)
            .setContentText(if (silenced) "Silenced. Still active until dismissed." else "Ringing (HOME-76 prototype)")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAlarm)
            .apply {
                // Only the ringing notification carries the full-screen intent, so updating it
                // after Silence doesn't relaunch the alarm screen.
                if (!silenced) {
                    setFullScreenIntent(openAlarm, true)
                    addAction(0, "Silence", serviceAction(ACTION_SILENCE, 11))
                }
            }
            .apply {
                if (AlarmProto.dismissRemainingMillis(AlarmProto.state.value) == 0L) {
                    addAction(0, "Dismiss", serviceAction(ACTION_DISMISS, 12))
                }
            }
            .build()
    }

    private fun serviceAction(action: String, requestCode: Int) = PendingIntent.getService(
        this, requestCode, intent(this, action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ensureChannel() {
        if (notificationManager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "Alarm prototype", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "HOME-76 test alarms (debug builds only)"
            setSound(null, null) // the service plays the sound itself, on the alarm stream
            enableVibration(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    /**
     * Root of the overlay window. Swallows Back (as a key event, or as a predictive-back callback
     * on Android 13+) and reports focus changes, which show when something covers the overlay.
     */
    private class OverlayRoot(
        context: Context,
        private val onBack: () -> Unit,
        private val onFocusChanged: (Boolean) -> Unit,
    ) : FrameLayout(context) {
        private var backCallback: Any? = null

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            onFocusChanged(hasWindowFocus)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val callback = OnBackInvokedCallback { onBack() }
                findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback,
                )
                backCallback = callback
            }
        }

        override fun onDetachedFromWindow() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                (backCallback as? OnBackInvokedCallback)?.let {
                    findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it)
                }
            }
            backCallback = null
            super.onDetachedFromWindow()
        }
    }

    companion object {
        const val ACTION_FIRE = "com.nblaisdell.home.alarmproto.FIRE"
        const val ACTION_SILENCE = "com.nblaisdell.home.alarmproto.SILENCE"
        const val ACTION_DISMISS = "com.nblaisdell.home.alarmproto.DISMISS"
        const val ACTION_FORCE_STOP = "com.nblaisdell.home.alarmproto.FORCE_STOP"
        const val ACTION_EMERGENCY = "com.nblaisdell.home.alarmproto.EMERGENCY"

        private const val CHANNEL_ID = "alarm_prototype"
        private const val NOTIFICATION_ID = 7601
        private const val EMERGENCY_PAUSE_MILLIS = 60_000L

        /** Alarm stream: plays through Do Not Disturb. */
        private val alarmAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        fun intent(context: Context, action: String) =
            Intent(context, AlarmProtoService::class.java).setAction(action)
    }
}
