package com.coremag.logger.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.MeteringPoint
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import java.util.concurrent.TimeUnit

enum class FocusMode { MACRO, AUTO, TAP, MANUAL, FIXED }

/**
 * Close-range focus for core photography.
 *
 * MACRO (default): the lens is driven to its closest focus distance with manual focus when the
 *   camera allows it, otherwise the camera's own macro autofocus is used.
 * TAP: focus and exposure on the point the user touched (in the macro range when possible).
 * MANUAL: the − / + buttons step the focus distance (in dioptres, 1/m).
 * AUTO: continuous autofocus.
 *
 * Note: phones whose "macro" is a separate wide-angle lens may not expose it to apps; then this
 * class works with the main camera's closest focus.
 */
@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
class FocusController(private val camera: Camera) {
    private val info = Camera2CameraInfo.from(camera.cameraInfo)
    private val ctl = Camera2CameraControl.from(camera.cameraControl)

    /** Closest focus in dioptres (0 = fixed focus). */
    val minFocusDiopters: Float = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    private val afModes: IntArray = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
    val canManual: Boolean get() = minFocusDiopters > 0f
    val hasMacroAf: Boolean get() = CameraMetadata.CONTROL_AF_MODE_MACRO in afModes

    var mode = FocusMode.MACRO; private set
    /** Current manual focus in dioptres. */
    var diopters = minFocusDiopters; private set

    /** Approximate focus distance in centimetres for MACRO/MANUAL, null otherwise. */
    val distanceCm: Float?
        get() = if ((mode == FocusMode.MACRO || mode == FocusMode.MANUAL) && canManual && diopters > 0f) 100f / diopters else null

    fun macro() {
        when {
            canManual -> { diopters = minFocusDiopters; applyManual(); mode = FocusMode.MACRO }
            hasMacroAf -> { macroAf(); centre(); mode = FocusMode.MACRO }
            afModes.isEmpty() || afModes.all { it == CameraMetadata.CONTROL_AF_MODE_OFF } -> mode = FocusMode.FIXED
            else -> auto()
        }
    }

    fun auto() {
        ctl.clearCaptureRequestOptions()
        camera.cameraControl.cancelFocusAndMetering()
        mode = FocusMode.AUTO
    }

    /** One step nearer (+) or farther (−). 12 steps cover the range from closest focus to infinity. */
    fun step(nearer: Boolean) {
        if (!canManual) return
        val d = minFocusDiopters / 12f
        diopters = (diopters + if (nearer) d else -d).coerceIn(0f, minFocusDiopters)
        applyManual()
        mode = FocusMode.MANUAL
    }

    fun tap(point: MeteringPoint) {
        if (hasMacroAf) macroAf() else ctl.clearCaptureRequestOptions()
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(8, TimeUnit.SECONDS)
            .build()
        camera.cameraControl.startFocusAndMetering(action)
        mode = FocusMode.TAP
    }

    private fun applyManual() {
        ctl.setCaptureRequestOptions(
            CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
                .build()
        )
    }

    private fun macroAf() {
        ctl.setCaptureRequestOptions(
            CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_MACRO)
                .build()
        )
    }

    private fun centre() {
        val p = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f)
        camera.cameraControl.startFocusAndMetering(
            FocusMeteringAction.Builder(p, FocusMeteringAction.FLAG_AF).disableAutoCancel().build()
        )
    }
}
