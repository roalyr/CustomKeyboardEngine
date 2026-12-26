package com.roalyr.customkeyboardengine

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * Utility class for displaying system-wide overlay popups.
 * Primarily used for showing error notifications that persist across different apps.
 */
class ClassFunctionsPopups {
    companion object {
        private var errorPopupView: View? = null

        fun showErrorPopup(windowManager: WindowManager, context: Context, tag: String, message: String) {
            // Always log the error even if an overlay popup cannot be shown.
            Log.e(tag, message)

            // Remove existing popup safely to prevent duplicates
            dismissErrorPopup(windowManager)

            if (!Settings.canDrawOverlays(context)) {
                return
            }

            // Inflate the custom error popup layout
            val inflater = LayoutInflater.from(context)
            val popupView = inflater.inflate(R.layout.error_notification_view, null).apply {
                findViewById<TextView>(R.id.error_message).text = message

                // Add click listener to a close button (e.g., ImageView with ID: error_close)
                findViewById<View>(R.id.error_close).setOnClickListener {
                    dismissErrorPopup(windowManager, this)
                }

                // Optional: Add a click listener anywhere on the popup to dismiss
                setOnClickListener {
                    dismissErrorPopup(windowManager, this)
                }
            }

            // Define WindowManager.LayoutParams for positioning
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, // Full width
                WindowManager.LayoutParams.WRAP_CONTENT, // Auto height
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, // Overlay permission
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER or Gravity.CENTER_HORIZONTAL // Position at the center
                y = Constants.ERROR_POPUP_MARGIN_TOP // Optional: Add some margin from the top edge
            }

            try {
                // Add the error popup to the WindowManager
                windowManager.addView(popupView, params)
                errorPopupView = popupView
            } catch (e: Exception) {
                errorPopupView = null
                Log.e(tag, "Error adding popup view: ${e.message}")
            }
        }

        // Function to dismiss the error popup manually
        fun dismissErrorPopup(windowManager: WindowManager, targetView: View? = errorPopupView) {
            val view = targetView ?: return
            if (errorPopupView === view) {
                errorPopupView = null
            }
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
                // View may have already been detached by the window manager
            }
        }
    }
}
