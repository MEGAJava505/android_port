package io.github.megajava505.androidport.input

import kotlin.math.abs

data class AxisEmission(
    val action: VirtualInputAction.Axis,
    val value: Float,
)

object InputLayoutEngine {
    fun hitTest(profile: InputProfile, x: Float, y: Float): InputControl? {
        if (!x.isFinite() || !y.isFinite() || x !in 0f..1f || y !in 0f..1f) return null
        return profile.controls.asReversed().firstOrNull { it.bounds.contains(x, y) }
    }

    fun actions(control: InputControl, trigger: InputTrigger): List<VirtualInputAction> =
        control.bindings.filter { it.trigger == trigger }.map(InputBinding::action)

    fun directionalActions(
        control: InputControl,
        deltaX: Float,
        deltaY: Float,
        threshold: Float = 0.3f,
    ): List<VirtualInputAction> {
        require(threshold in 0f..1f)
        if (!deltaX.isFinite() || !deltaY.isFinite()) return emptyList()
        val trigger = if (abs(deltaX) >= abs(deltaY)) {
            when {
                deltaX <= -threshold -> InputTrigger.MOVE_LEFT
                deltaX >= threshold -> InputTrigger.MOVE_RIGHT
                else -> return emptyList()
            }
        } else {
            when {
                deltaY <= -threshold -> InputTrigger.MOVE_UP
                deltaY >= threshold -> InputTrigger.MOVE_DOWN
                else -> return emptyList()
            }
        }
        return actions(control, trigger)
    }

    fun axisActions(
        control: InputControl,
        normalizedX: Float,
        normalizedY: Float,
        deadZone: Float = 0.08f,
    ): List<AxisEmission> {
        require(deadZone in 0f..<1f)
        if (!normalizedX.isFinite() || !normalizedY.isFinite()) return emptyList()
        val x = applyDeadZone(normalizedX.coerceIn(-1f, 1f), deadZone)
        val y = applyDeadZone(normalizedY.coerceIn(-1f, 1f), deadZone)
        return control.bindings.mapNotNull { binding ->
            val action = binding.action as? VirtualInputAction.Axis ?: return@mapNotNull null
            val raw = when (binding.trigger) {
                InputTrigger.MOVE_X -> x
                InputTrigger.MOVE_Y -> y
                else -> return@mapNotNull null
            }
            AxisEmission(action, (raw * action.scale).coerceIn(-1f, 1f))
        }
    }

    private fun applyDeadZone(value: Float, deadZone: Float): Float {
        if (abs(value) <= deadZone) return 0f
        val magnitude = ((abs(value) - deadZone) / (1f - deadZone)).coerceIn(0f, 1f)
        return if (value < 0) -magnitude else magnitude
    }
}
