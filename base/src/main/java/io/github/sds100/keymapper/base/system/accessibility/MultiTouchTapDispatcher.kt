package io.github.sds100.keymapper.base.system.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.Build
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps several tap-and-hold points pressed at the same time.
 *
 * AccessibilityService.dispatchGesture() cancels every gesture that is still running, so
 * dispatching one gesture per key would release the previous key as soon as the next key is
 * pressed. All held points therefore have to be part of the same multi-touch gesture.
 *
 * AOSP only accepts a gesture that continues a previous one if its first step contains exactly
 * the previous pointers and no new ones (see MotionEventInjector.prepareToContinueOldGesture).
 * To add another finger anyway, the existing fingers are continued at time 0 and the new finger
 * starts 1 ms later. The first step then only contains the old fingers, while the new finger is
 * added to the same gesture a moment later.
 *
 * Every gesture is short (a few milliseconds) and finished before the next one is dispatched.
 * willContinue keeps the pointers down after the gesture itself has completed, so they can be
 * continued by the next state change.
 */
class MultiTouchTapDispatcher(
    private val service: AccessibilityService,
    private val displayIdProvider: () -> Int,
) {
    private companion object {
        /** How long a held pointer is kept in one dispatch before it is continued again. */
        private const val SLICE_DURATION_MS = 1L

        /** Delay used so the first gesture step contains only the already held pointers. */
        private const val NEW_POINTER_DELAY_MS = 1L

        /** Duration of a normal tap. */
        private const val TAP_DURATION_MS = 1L

        /** Safety limit in case the system never reports the gesture result. */
        private const val GESTURE_TIMEOUT_MS = 250L
    }

    private data class Hold(
        val x: Int,
        val y: Int,
        var stroke: StrokeDescription,
    )

    private val holds = mutableListOf<Hold>()

    /**
     * Presses [x], [y] and keeps it pressed until [release] is called for the same point.
     *
     * A repeated press for a point that is already held is ignored. This also makes key
     * auto-repeat harmless and prevents a missed UP from leaking extra reference counts.
     */
    @Synchronized
    fun press(x: Int, y: Int): Boolean {
        if (holds.any { it.x == x && it.y == y }) {
            return true
        }

        if (holds.size >= GestureDescription.getMaxStrokeCount()) {
            return false
        }

        val newStroke = StrokeDescription(
            stationaryPath(x, y),
            if (holds.isEmpty()) 0L else NEW_POINTER_DELAY_MS,
            SLICE_DURATION_MS,
            true,
        )

        val continued = continueHeldStrokes()
        val success = dispatchStrokes(continued.map { it.second } + newStroke)

        if (success) {
            updateHeldStrokes(continued)
            holds.add(Hold(x, y, newStroke))
        } else {
            // The old pointers may have been cancelled by the failed dispatch. Forget them
            // rather than continuing strokes that no longer belong to a live gesture.
            holds.clear()
        }

        return success
    }

    /**
     * Releases the point at [x], [y] while keeping every other held point pressed.
     */
    @Synchronized
    fun release(x: Int, y: Int): Boolean {
        val hold = holds.lastOrNull { it.x == x && it.y == y } ?: return true

        val continued = holds.map { current ->
            current to current.stroke.continueStroke(
                stationaryPath(current.x, current.y),
                0L,
                SLICE_DURATION_MS,
                current !== hold,
            )
        }

        val success = dispatchStrokes(continued.map { it.second })

        if (success) {
            updateHeldStrokes(continued.filter { it.first !== hold })
            holds.remove(hold)
        } else {
            holds.clear()
        }

        return success
    }

    /**
     * Performs a normal (non-hold) tap. If other points are held they stay pressed and become
     * part of the same gesture so the tap does not cancel them.
     */
    @Synchronized
    fun tap(x: Int, y: Int): Boolean {
        if (holds.size >= GestureDescription.getMaxStrokeCount()) {
            return false
        }

        val continued = continueHeldStrokes()
        val tapDelay = if (holds.isEmpty()) 0L else NEW_POINTER_DELAY_MS

        val tapStroke = StrokeDescription(
            stationaryPath(x, y),
            tapDelay,
            TAP_DURATION_MS,
            false,
        )

        val success = dispatchStrokes(continued.map { it.second } + tapStroke)

        if (success) {
            updateHeldStrokes(continued)
        } else {
            holds.clear()
        }

        return success
    }

    /**
     * Lifts every held point. Called when the accessibility service goes away or the controller
     * resets so no pointer is left stuck on the screen.
     */
    @Synchronized
    fun releaseAll() {
        if (holds.isEmpty()) return

        val continued = holds.map { current ->
            current.stroke.continueStroke(
                stationaryPath(current.x, current.y),
                0L,
                SLICE_DURATION_MS,
                false,
            )
        }

        // No need to wait here. This is a cleanup path and the service may be tearing down.
        try {
            dispatchGesture(buildGesture(continued), null)
        } catch (_: Throwable) {
            // The service may already be gone.
        }
        holds.clear()
    }

    private fun continueHeldStrokes(): List<Pair<Hold, StrokeDescription>> = holds.map { current ->
        current to current.stroke.continueStroke(
            stationaryPath(current.x, current.y),
            0L,
            SLICE_DURATION_MS,
            true,
        )
    }

    private fun updateHeldStrokes(continued: List<Pair<Hold, StrokeDescription>>) {
        for ((hold, stroke) in continued) {
            hold.stroke = stroke
        }
    }

    private fun buildGesture(strokes: List<StrokeDescription>): GestureDescription {
        val builder = GestureDescription.Builder()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(displayIdProvider())
        }

        for (stroke in strokes) {
            builder.addStroke(stroke)
        }

        return builder.build()
    }

    private fun stationaryPath(x: Int, y: Int) = Path().apply {
        moveTo(x.toFloat(), y.toFloat())
    }

    private fun dispatchStrokes(strokes: List<StrokeDescription>): Boolean = try {
        dispatchAndWait(buildGesture(strokes))
    } catch (_: Throwable) {
        false
    }

    private fun dispatchAndWait(gesture: GestureDescription): Boolean {
        // Gesture callbacks are delivered on the service's main thread. This method is called
        // from the gesture dispatcher (a background thread), but guard against a main-thread
        // caller anyway so it can never deadlock itself.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return dispatchGesture(gesture, null)
        }

        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)

        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completed.set(true)
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                completed.set(false)
                latch.countDown()
            }
        }

        if (!dispatchGesture(gesture, callback)) {
            return false
        }

        val finished = try {
            latch.await(GESTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

        return finished && completed.get()
    }

    private fun dispatchGesture(
        gesture: GestureDescription,
        callback: GestureResultCallback?,
    ): Boolean = try {
        service.dispatchGesture(gesture, callback, null)
    } catch (_: Throwable) {
        false
    }
}
