package com.nblaisdell.home.alarm

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * The phone's soft lock (HOME-87): an opaque window above every app, edge to edge, that Home,
 * Back and Recents don't remove. Needs "Display over other apps"; without it [show] does nothing
 * and the alarm falls back to its full-screen notification.
 *
 * [owner] is the lifecycle and saved-state owner of the window's ComposeView (the service), since
 * a service window has no activity to provide them.
 */
class OverlayWindow<T>(
    private val context: Context,
    private val owner: T,
) where T : LifecycleOwner, T : SavedStateRegistryOwner {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: View? = null

    val shown: Boolean get() = view != null

    /** Adds the window with [content]; false if the permission is missing or the system refused. */
    fun show(content: @Composable () -> Unit): Boolean {
        if (view != null) return true
        if (!Settings.canDrawOverlays(context)) {
            EnforcementState.log("No overlay: \"Display over other apps\" isn't granted")
            return false
        }
        val compose = ComposeView(context).apply { setContent(content) }
        val root = OverlayRoot(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            addView(compose)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE,
        ).apply {
            title = "HomeEnforcementOverlay"
            // The override asks for a typed reason: keep the field above the keyboard.
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Behind the status and navigation bars too, so no strip of the app underneath
                // shows; the screen pads its content with the insets.
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        return try {
            windowManager.addView(root, params)
            view = root
            EnforcementState.log("Overlay shown")
            true
        } catch (e: Exception) {
            EnforcementState.log("Overlay failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    fun hide(reason: String) {
        val v = view ?: return
        view = null
        runCatching { windowManager.removeViewImmediate(v) }
        EnforcementState.log("Overlay hidden ($reason)")
    }

    /**
     * Swallows Back, which arrives both as a key event and (Android 13+) as a predictive-back
     * callback, so it never closes the window.
     */
    private class OverlayRoot(context: Context) : FrameLayout(context) {
        private var backCallback: Any? = null

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
            return super.dispatchKeyEvent(event)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val callback = OnBackInvokedCallback { }
                findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
                backCallback = callback
            }
        }

        override fun onDetachedFromWindow() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                (backCallback as? OnBackInvokedCallback)?.let { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) }
            }
            backCallback = null
            super.onDetachedFromWindow()
        }
    }
}
