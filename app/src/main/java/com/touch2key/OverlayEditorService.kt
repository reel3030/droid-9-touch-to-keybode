package com.touch2key

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Optional overlay editor. Started ONLY by explicit user action from MainActivity.
 * Requires SYSTEM_ALERT_WINDOW permission, which is requested only when the user
 * explicitly launches this mode. The overlay is fully removed on save/close/destroy.
 */
class OverlayEditorService : Service() {

    companion object {
        const val EXTRA_X = "x"
        const val EXTRA_Y = "y"
        const val EXTRA_SCREEN_W = "screen_w"
        const val EXTRA_SCREEN_H = "screen_h"
    }

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var refW: Int = 1920
    private var refH: Int = 1200

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Defensive check: never show overlay without explicit permission.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.msg_overlay_permission_needed, Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }

        refW = intent?.getIntExtra(EXTRA_SCREEN_W, 1920)?.coerceAtLeast(1) ?: 1920
        refH = intent?.getIntExtra(EXTRA_SCREEN_H, 1200)?.coerceAtLeast(1) ?: 1200
        val initX = intent?.getIntExtra(EXTRA_X, refW / 2) ?: (refW / 2)
        val initY = intent?.getIntExtra(EXTRA_Y, refH / 2) ?: (refH / 2)

        if (overlayView != null) {
            // Already showing; just update position.
            updatePositionFromRef(initX, initY)
            return START_NOT_STICKY
        }

        showOverlay(initX, initY)
        return START_NOT_STICKY
    }

    private fun showOverlay(initRefX: Int, initRefY: Int) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val density = resources.displayMetrics.density
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xDD222222.toInt())
            val pad = (8 * density).roundToInt()
            setPadding(pad, pad, pad, pad)
        }

        val title = TextView(this).apply {
            text = "オーバーレイ座標編集"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
        }
        val coordText = TextView(this).apply {
            setTextColor(0xFFFFEE58.toInt())
            textSize = 16f
        }
        val hint = TextView(this).apply {
            text = getString(R.string.overlay_hint)
            setTextColor(0xFFCCCCCC.toInt())
            textSize = 11f
        }

        val btnSave = Button(this).apply { text = getString(R.string.overlay_save) }
        val btnClose = Button(this).apply { text = getString(R.string.overlay_close) }

        val marker = TextView(this).apply {
            text = "+"
            textSize = 28f
            setTextColor(0xFFFF5252.toInt())
            gravity = Gravity.CENTER
            setBackgroundColor(0x55FFFFFF)
            val size = (48 * density).roundToInt()
            minimumWidth = size
            minimumHeight = size
        }

        panel.addView(marker)
        panel.addView(title)
        panel.addView(coordText)
        panel.addView(hint)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(btnSave)
        btnRow.addView(btnClose)
        panel.addView(btnRow)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        // Convert initial ref coords to real screen coords.
        val realW = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val realH = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        params.x = (initRefX.toFloat() * realW / refW.toFloat()).roundToInt().coerceIn(0, realW - 1)
        params.y = (initRefY.toFloat() * realH / refH.toFloat()).roundToInt().coerceIn(0, realH - 1)

        fun currentRef(): Pair<Int, Int> {
            val rx = (params.x.toFloat() * refW / realW.toFloat()).roundToInt().coerceIn(0, refW - 1)
            val ry = (params.y.toFloat() * refH / realH.toFloat()).roundToInt().coerceIn(0, refH - 1)
            return Pair(rx, ry)
        }

        fun refreshCoordText() {
            val (rx, ry) = currentRef()
            coordText.text = "X=$rx  Y=$ry  (ref ${refW}x${refH} / screen ${realW}x${realH})"
        }

        refreshCoordText()

        // Drag by touching the marker.
        marker.setOnTouchListener(object : View.OnTouchListener {
            private var downRawX = 0f
            private var downRawY = 0f
            private var startX = 0
            private var startY = 0

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downRawX).roundToInt()
                        val dy = (event.rawY - downRawY).roundToInt()
                        params.x = (startX + dx).coerceIn(0, realW - 1)
                        params.y = (startY + dy).coerceIn(0, realH - 1)
                        try {
                            wm.updateViewLayout(panel, params)
                        } catch (_: Throwable) {}
                        refreshCoordText()
                        return true
                    }
                }
                return false
            }
        })

        btnSave.setOnClickListener {
            val (rx, ry) = currentRef()
            Prefs.setLastOverlayPoint(this, rx, ry)
            Toast.makeText(this, getString(R.string.overlay_saved) + " ($rx,$ry)", Toast.LENGTH_SHORT).show()
            stopSelf() // onDestroy removes the view
        }
        btnClose.setOnClickListener {
            stopSelf() // onDestroy removes the view
        }

        overlayView = panel
        layoutParams = params

        try {
            wm.addView(panel, params)
        } catch (t: Throwable) {
            overlayView = null
            layoutParams = null
            Toast.makeText(this, "オーバーレイ表示失敗: ${t.message}", Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    private fun updatePositionFromRef(refX: Int, refY: Int) {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val realW = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val realH = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        params.x = (refX.toFloat() * realW / refW.toFloat()).roundToInt().coerceIn(0, realW - 1)
        params.y = (refY.toFloat() * realH / refH.toFloat()).roundToInt().coerceIn(0, realH - 1)
        try {
            wm.updateViewLayout(view, params)
        } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    private fun removeOverlay() {
        val wm = windowManager
        val view = overlayView
        if (wm != null && view != null) {
            try {
                wm.removeView(view)
            } catch (_: Throwable) {
                // Already removed; ignore.
            }
        }
        overlayView = null
        layoutParams = null
        windowManager = null
    }
}
