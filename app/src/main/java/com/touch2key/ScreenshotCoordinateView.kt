package com.touch2key

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

class ScreenshotCoordinateView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface OnCoordinateChangedListener {
        fun onCoordinateChanged(x: Int, y: Int)
    }

    private var bitmap: Bitmap? = null
    private var refW: Int = 1920
    private var refH: Int = 1200

    private var markerX: Int = 0
    private var markerY: Int = 0
    private var hasMarker: Boolean = false

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 229, 57, 53)
        style = Paint.Style.FILL
    }
    private val markerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 28f
        typeface = Typeface.MONOSPACE
        setShadowLayer(4f, 1f, 1f, Color.BLACK)
    }

    private var drawRect = RectF()

    var listener: OnCoordinateChangedListener? = null

    fun setReferenceSize(width: Int, height: Int) {
        refW = width.coerceAtLeast(1)
        refH = height.coerceAtLeast(1)
        invalidate()
    }

    fun setImageUri(uri: Uri) {
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bmp = BitmapFactory.decodeStream(input)
                bitmap?.recycle()
                bitmap = bmp
            }
        } catch (_: Throwable) {
            bitmap = null
        }
        invalidate()
    }

    fun setMarker(x: Int, y: Int) {
        markerX = x.coerceIn(0, refW - 1)
        markerY = y.coerceIn(0, refH - 1)
        hasMarker = true
        invalidate()
    }

    fun getMarkerX(): Int = markerX
    fun getMarkerY(): Int = markerY

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(17, 17, 17))

        val bmp = bitmap
        if (bmp != null) {
            computeDrawRect(bmp.width, bmp.height)
            canvas.drawBitmap(bmp, null, drawRect, imagePaint)
            // Border
            val border = Paint().apply {
                style = Paint.Style.STROKE
                color = Color.argb(120, 255, 255, 255)
                strokeWidth = 2f
            }
            canvas.drawRect(drawRect, border)
        } else {
            textPaint.textSize = 32f
            canvas.drawText("スクリーンショット未選択", 40f, height / 2f, textPaint)
            computeDrawRect(refW, refH) // still define rect for taps
        }

        if (hasMarker) {
            val p = refToView(markerX, markerY)
            canvas.drawLine(drawRect.left, p.y, drawRect.right, p.y, crossPaint)
            canvas.drawLine(p.x, drawRect.top, p.x, drawRect.bottom, crossPaint)
            canvas.drawCircle(p.x, p.y, 12f, markerPaint)
            canvas.drawCircle(p.x, p.y, 12f, markerStrokePaint)
            canvas.drawText("($markerX, $markerY)", p.x + 16f, p.y - 16f, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val x = event.x
                val y = event.y
                if (drawRect.contains(x, y)) {
                    val ref = viewToRef(x, y)
                    markerX = ref.first
                    markerY = ref.second
                    hasMarker = true
                    listener?.onCoordinateChanged(markerX, markerY)
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun computeDrawRect(imgW: Int, imgH: Int) {
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val iw = imgW.toFloat().coerceAtLeast(1f)
        val ih = imgH.toFloat().coerceAtLeast(1f)
        val scale = min(vw / iw, vh / ih)
        val dw = iw * scale
        val dh = ih * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        drawRect.set(left, top, left + dw, top + dh)
    }

    private fun viewToRef(vx: Float, vy: Float): Pair<Int, Int> {
        val rx = ((vx - drawRect.left) / drawRect.width() * refW).toInt()
        val ry = ((vy - drawRect.top) / drawRect.height() * refH).toInt()
        return Pair(rx.coerceIn(0, refW - 1), ry.coerceIn(0, refH - 1))
    }

    private fun refToView(rx: Int, ry: Int): PointF {
        val vx = drawRect.left + (rx.toFloat() / refW.toFloat()) * drawRect.width()
        val vy = drawRect.top + (ry.toFloat() / refH.toFloat()) * drawRect.height()
        return PointF(vx, vy)
    }

    fun recycleBitmap() {
        bitmap?.recycle()
        bitmap = null
    }
}
