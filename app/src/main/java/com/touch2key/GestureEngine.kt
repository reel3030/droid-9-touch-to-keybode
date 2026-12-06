package com.touch2key

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Multi-touch gesture engine for Android 9 (API 28) AccessibilityService.dispatchGesture().
 *
 * Key design points:
 * - Each held key corresponds to one finger (one StrokeDescription).
 * - Every state change dispatches a new GestureDescription containing ALL currently held fingers.
 * - Held fingers are sent with willContinue=true and short slices, then periodically renewed
 *   by a keep-alive so the long press never times out.
 * - A released finger is sent once with willContinue=false while other fingers remain continuing.
 * - This prevents an unrelated key release/press from canceling an already-held key.
 */
class GestureEngine(private val service: AccessibilityService) {

    companion object {
        private const val TAG = "GestureEngine"
        private const val SLICE_MS = 250L          // duration of each continuing slice
        private const val KEEP_ALIVE_MS = 180L     // re-dispatch before slice ends
        private const val RELEASE_MS = 10L         // short end slice
        private const val TAP_MOVE_PX = 0.5f       // tiny move to keep path valid
    }

    private val handler = Handler(Looper.getMainLooper())
    private val held = LinkedHashMap<Int, PointF>() // keyId -> screen point
    private var generation: Long = 0L
    private var dispatchInFlight: Boolean = false
    private var pendingReschedule: Boolean = false

    private val keepAliveRunnable = Runnable {
        if (held.isNotEmpty()) {
            dispatchGestureInternal(releasingKeyId = null, isKeepAlive = true)
        }
    }

    @Synchronized
    fun onKeyDown(keyId: Int, x: Float, y: Float) {
        if (held.containsKey(keyId)) {
            // Already held (key repeat). Ignore to avoid disrupting ongoing multi-touch.
            return
        }
        held[keyId] = PointF(x, y)
        dispatchGestureInternal(releasingKeyId = null, isKeepAlive = false)
    }

    @Synchronized
    fun onKeyUp(keyId: Int) {
        if (!held.containsKey(keyId)) {
            return
        }
        // Dispatch a gesture that ends this finger but keeps others.
        dispatchGestureInternal(releasingKeyId = keyId, isKeepAlive = false)
    }

    @Synchronized
    fun cancelAll() {
        held.clear()
        generation++
        pendingReschedule = false
        handler.removeCallbacks(keepAliveRunnable)
        // Nothing to dispatch: no active strokes. Existing gesture will end naturally.
    }

    @Synchronized
    fun hasHeldKeys(): Boolean = held.isNotEmpty()

    @Synchronized
    private fun dispatchGestureInternal(releasingKeyId: Int?, isKeepAlive: Boolean) {
        handler.removeCallbacks(keepAliveRunnable)

        // Snapshot state for this dispatch.
        val snapshot = LinkedHashMap<Int, PointF>(held)
        val releasing = if (releasingKeyId != null && snapshot.containsKey(releasingKeyId)) releasingKeyId else null

        // If releasing a key, it must be part of this dispatch (as willContinue=false),
        // then removed from held state afterwards.
        if (releasing != null) {
            // keep it in snapshot for this dispatch, remove from held state now
            held.remove(releasing)
        }

        if (snapshot.isEmpty()) {
            return
        }

        val builder = GestureDescription.Builder()
        var strokeCount = 0

        for ((keyId, point) in snapshot) {
            val isReleasing = (keyId == releasing)
            val path = Path().apply {
                moveTo(point.x, point.y)
                // Tiny wiggle to ensure a valid path; end at same point.
                lineTo(point.x + TAP_MOVE_PX, point.y + TAP_MOVE_PX)
            }
            val duration = if (isReleasing) RELEASE_MS else SLICE_MS
            val willContinue = !isReleasing

            try {
                val stroke = GestureDescription.StrokeDescription(path, 0, duration, willContinue)
                builder.addStroke(stroke)
                strokeCount++
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to build stroke for keyId=$keyId", t)
            }
        }

        if (strokeCount == 0) return

        val gesture: GestureDescription = try {
            builder.build()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to build gesture", t)
            return
        }

        val myGeneration = ++generation
        dispatchInFlight = true

        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onDispatchFinished(myGeneration, success = true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onDispatchFinished(myGeneration, success = false)
            }
        }

        val ok = try {
            service.dispatchGesture(gesture, callback, handler)
        } catch (t: Throwable) {
            Log.e(TAG, "dispatchGesture threw", t)
            false
        }

        if (!ok) {
            dispatchInFlight = false
            Log.w(TAG, "dispatchGesture returned false (generation=$myGeneration)")
            // If we still have held keys, try to recover with a fresh dispatch shortly.
            if (held.isNotEmpty()) {
                pendingReschedule = true
                handler.postDelayed({
                    synchronized(this@GestureEngine) {
                        if (pendingReschedule && held.isNotEmpty()) {
                            pendingReschedule = false
                            dispatchGestureInternal(releasingKeyId = null, isKeepAlive = true)
                        }
                    }
                }, 50L)
            }
        }
    }

    @Synchronized
    private fun onDispatchFinished(finishedGeneration: Long, success: Boolean) {
        dispatchInFlight = false
        if (finishedGeneration != generation) {
            // A newer dispatch superseded this one.
            return
        }
        if (held.isNotEmpty()) {
            // Continue holding: schedule next keep-alive slice.
            handler.removeCallbacks(keepAliveRunnable)
            val delay = if (success) KEEP_ALIVE_MS else 50L
            handler.postDelayed(keepAliveRunnable, delay)
        } else {
            // No held keys remain; nothing to continue.
            handler.removeCallbacks(keepAliveRunnable)
        }
    }
}
