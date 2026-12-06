package com.touch2key

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class CoordinatePickerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IMAGE_URI = "image_uri"
        const val EXTRA_X = "x"
        const val EXTRA_Y = "y"
        const val EXTRA_SCREEN_W = "screen_w"
        const val EXTRA_SCREEN_H = "screen_h"
    }

    private lateinit var coordinateView: ScreenshotCoordinateView
    private lateinit var editX: EditText
    private lateinit var editY: EditText

    private var screenW: Int = 1920
    private var screenH: Int = 1200

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_coordinate_picker)

        coordinateView = findViewById(R.id.coordinateView)
        editX = findViewById(R.id.editPickX)
        editY = findViewById(R.id.editPickY)

        screenW = intent.getIntExtra(EXTRA_SCREEN_W, 1920).coerceAtLeast(1)
        screenH = intent.getIntExtra(EXTRA_SCREEN_H, 1200).coerceAtLeast(1)
        val x = intent.getIntExtra(EXTRA_X, 0).coerceIn(0, screenW - 1)
        val y = intent.getIntExtra(EXTRA_Y, 0).coerceIn(0, screenH - 1)

        coordinateView.setReferenceSize(screenW, screenH)
        val uriStr = intent.getStringExtra(EXTRA_IMAGE_URI)
        if (uriStr != null) {
            try {
                coordinateView.setImageUri(Uri.parse(uriStr))
            } catch (_: Throwable) {
                Toast.makeText(this, "画像を読み込めませんでした", Toast.LENGTH_SHORT).show()
            }
        }

        coordinateView.listener = object : ScreenshotCoordinateView.OnCoordinateChangedListener {
            override fun onCoordinateChanged(nx: Int, ny: Int) {
                editX.setText(nx.toString())
                editY.setText(ny.toString())
            }
        }

        setMarker(x, y)

        findViewById<TextView>(R.id.textPickerResolution).text = "${screenW}x${screenH}"

        bindNudge(R.id.btnPickXMinus10, editX, -10, screenW - 1)
        bindNudge(R.id.btnPickXMinus1, editX, -1, screenW - 1)
        bindNudge(R.id.btnPickXPlus1, editX, +1, screenW - 1)
        bindNudge(R.id.btnPickXPlus10, editX, +10, screenW - 1)
        bindNudge(R.id.btnPickYMinus10, editY, -10, screenH - 1)
        bindNudge(R.id.btnPickYMinus1, editY, -1, screenH - 1)
        bindNudge(R.id.btnPickYPlus1, editY, +1, screenH - 1)
        bindNudge(R.id.btnPickYPlus10, editY, +10, screenH - 1)

        // Apply manual input when focus leaves / user confirms via IME done is not necessary;
        // we read values on confirm. Also add a small "apply" by tapping marker update on confirm.

        findViewById<Button>(R.id.btnPickerCancel).setOnClickListener {
            setResult(Activity.RESULT_CANCELED)
            finish()
        }
        findViewById<Button>(R.id.btnPickerConfirm).setOnClickListener {
            val rx = (editX.text.toString().toIntOrNull() ?: 0).coerceIn(0, screenW - 1)
            val ry = (editY.text.toString().toIntOrNull() ?: 0).coerceIn(0, screenH - 1)
            val data = Intent().apply {
                putExtra(EXTRA_X, rx)
                putExtra(EXTRA_Y, ry)
            }
            setResult(Activity.RESULT_OK, data)
            finish()
        }
    }

    private fun setMarker(x: Int, y: Int) {
        val cx = x.coerceIn(0, screenW - 1)
        val cy = y.coerceIn(0, screenH - 1)
        editX.setText(cx.toString())
        editY.setText(cy.toString())
        coordinateView.setMarker(cx, cy)
    }

    private fun bindNudge(buttonId: Int, target: EditText, delta: Int, max: Int) {
        findViewById<Button>(buttonId).setOnClickListener {
            val v = (target.text.toString().toIntOrNull() ?: 0) + delta
            val clamped = v.coerceIn(0, max)
            target.setText(clamped.toString())
            // Update marker live.
            val x = (editX.text.toString().toIntOrNull() ?: 0).coerceIn(0, screenW - 1)
            val y = (editY.text.toString().toIntOrNull() ?: 0).coerceIn(0, screenH - 1)
            coordinateView.setMarker(x, y)
        }
    }

    override fun onDestroy() {
        coordinateView.recycleBitmap()
        super.onDestroy()
    }
}
