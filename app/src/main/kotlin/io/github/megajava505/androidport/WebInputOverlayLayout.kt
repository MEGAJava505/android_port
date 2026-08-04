package io.github.megajava505.androidport

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.FrameLayout
import io.github.megajava505.androidport.input.InputControl
import io.github.megajava505.androidport.input.InputControlKind
import io.github.megajava505.androidport.input.InputLayoutEngine
import io.github.megajava505.androidport.input.InputProfile
import io.github.megajava505.androidport.input.InputTrigger
import io.github.megajava505.androidport.input.VirtualInputAction
import io.github.megajava505.androidport.input.VirtualKey

/**
 * Android rendering adapter for the platform-independent input profile model.
 * It deliberately emits normal input events instead of exposing a JavaScript bridge.
 */
@SuppressLint("ViewConstructor")
internal class WebInputOverlayLayout(
    context: Context,
    private val target: WebView,
    profile: InputProfile,
) : FrameLayout(context) {
    private val dispatcher = WebInputDispatcher(target)
    private val controls = profile.controls.map { control ->
        control to OverlayControlView(context, control, dispatcher)
    }

    init {
        isMotionEventSplittingEnabled = true
        addView(target)
        controls.forEach { (_, view) -> addView(view) }
    }

    fun releasePressedControls() {
        controls.forEach { (_, view) -> view.releaseInput() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        target.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        controls.forEach { (control, view) ->
            val bounds = control.bounds
            val controlWidth = ((bounds.right - bounds.left) * width).toInt().coerceAtLeast(1)
            val controlHeight = ((bounds.bottom - bounds.top) * height).toInt().coerceAtLeast(1)
            view.measure(
                MeasureSpec.makeMeasureSpec(controlWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(controlHeight, MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top
        target.layout(0, 0, width, height)
        controls.forEach { (control, view) ->
            val bounds = control.bounds
            val controlLeft = (bounds.left * width).toInt()
            val controlTop = (bounds.top * height).toInt()
            val controlRight = (bounds.right * width).toInt()
            val controlBottom = (bounds.bottom * height).toInt()
            view.layout(controlLeft, controlTop, controlRight, controlBottom)
        }
    }
}

@SuppressLint("ViewConstructor")
private class OverlayControlView(
    context: Context,
    private val control: InputControl,
    private val dispatcher: WebInputDispatcher,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb((control.opacity * 255).toInt(), 32, 36, 44)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            14f,
            resources.displayMetrics,
        )
        isFakeBoldText = true
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val drawBounds = RectF()
    private var heldActions = emptyList<VirtualInputAction>()
    private var isHeld = false
    private var touchClickAlreadyDispatched = false

    init {
        contentDescription = control.label
        isClickable = true
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = 14f * density
        drawBounds.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(drawBounds, radius, radius, backgroundPaint)
        canvas.drawRoundRect(drawBounds, radius, radius, outlinePaint)
        if (control.kind == InputControlKind.DPAD) drawDpadGuides(canvas)
        val baseline = height / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(control.label, width / 2f, baseline, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = when (control.kind) {
        InputControlKind.BUTTON -> handleButton(event)
        InputControlKind.DPAD -> handleDirectional(event)
        InputControlKind.STICK -> handleDirectional(event)
        InputControlKind.TOUCHPAD -> false
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (!touchClickAlreadyDispatched) {
            val tapActions = InputLayoutEngine.actions(control, InputTrigger.TAP)
            if (tapActions.isNotEmpty()) {
                dispatcher.tapAll(tapActions)
            } else {
                dispatcher.dispatchAll(InputLayoutEngine.actions(control, InputTrigger.PRESS), pressed = true)
                dispatcher.dispatchAll(InputLayoutEngine.actions(control, InputTrigger.RELEASE), pressed = false)
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        releaseInput()
        super.onDetachedFromWindow()
    }

    fun releaseInput() {
        if (isHeld) {
            dispatcher.dispatchAll(InputLayoutEngine.actions(control, InputTrigger.RELEASE), pressed = false)
        }
        isHeld = false
        releaseHeldActions()
        isPressed = false
    }

    private fun handleButton(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isHeld = true
                isPressed = true
                dispatcher.dispatchAll(InputLayoutEngine.actions(control, InputTrigger.PRESS), pressed = true)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isHeld) return false
                dispatcher.dispatchAll(InputLayoutEngine.actions(control, InputTrigger.RELEASE), pressed = false)
                dispatcher.tapAll(InputLayoutEngine.actions(control, InputTrigger.TAP))
                isHeld = false
                isPressed = false
                reportTouchClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dispatcher.dispatchAll(InputLayoutEngine.actions(control, InputTrigger.RELEASE), pressed = false)
                isHeld = false
                isPressed = false
                return true
            }

            else -> return isHeld
        }
    }

    private fun handleDirectional(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            -> {
                val normalizedX = event.x / width.coerceAtLeast(1) * 2f - 1f
                val normalizedY = event.y / height.coerceAtLeast(1) * 2f - 1f
                val nextActions = InputLayoutEngine.directionalActions(control, normalizedX, normalizedY)
                if (nextActions != heldActions) {
                    dispatcher.dispatchAll(heldActions, pressed = false)
                    dispatcher.dispatchAll(nextActions, pressed = true)
                    heldActions = nextActions
                }
                isPressed = nextActions.isNotEmpty()
                return true
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                releaseHeldActions()
                isPressed = false
                if (event.actionMasked == MotionEvent.ACTION_UP) reportTouchClick()
                return true
            }

            else -> return false
        }
    }

    private fun releaseHeldActions() {
        dispatcher.dispatchAll(heldActions, pressed = false)
        heldActions = emptyList()
    }

    private fun reportTouchClick() {
        touchClickAlreadyDispatched = true
        try {
            performClick()
        } finally {
            touchClickAlreadyDispatched = false
        }
    }

    private fun drawDpadGuides(canvas: Canvas) {
        canvas.drawLine(width / 3f, 0f, width / 3f, height.toFloat(), outlinePaint)
        canvas.drawLine(width * 2f / 3f, 0f, width * 2f / 3f, height.toFloat(), outlinePaint)
        canvas.drawLine(0f, height / 3f, width.toFloat(), height / 3f, outlinePaint)
        canvas.drawLine(0f, height * 2f / 3f, width.toFloat(), height * 2f / 3f, outlinePaint)
    }
}

private class WebInputDispatcher(private val target: WebView) {
    fun dispatchAll(actions: List<VirtualInputAction>, pressed: Boolean) {
        actions.forEach { action -> dispatch(action, pressed) }
    }

    fun tapAll(actions: List<VirtualInputAction>) {
        actions.forEach { action ->
            dispatch(action, pressed = true)
            dispatch(action, pressed = false)
        }
    }

    private fun dispatch(action: VirtualInputAction, pressed: Boolean) {
        when (action) {
            is VirtualInputAction.Key -> dispatchKey(action.key, pressed)
            VirtualInputAction.OpenKeyboard -> if (pressed) openKeyboard()
            is VirtualInputAction.Axis,
            is VirtualInputAction.GamepadButton,
            is VirtualInputAction.MouseButton,
            -> Unit
        }
    }

    private fun dispatchKey(key: VirtualKey, pressed: Boolean) {
        val keyCode = key.toAndroidKeyCode() ?: return
        val now = SystemClock.uptimeMillis()
        target.requestFocus()
        target.dispatchKeyEvent(
            KeyEvent(
                now,
                now,
                if (pressed) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
                keyCode,
                0,
            ),
        )
    }

    private fun openKeyboard() {
        target.requestFocus()
        val inputMethod = target.context.getSystemService(InputMethodManager::class.java)
        inputMethod?.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)
    }
}

private fun VirtualKey.toAndroidKeyCode(): Int? = when (this) {
    VirtualKey.ENTER -> KeyEvent.KEYCODE_ENTER
    VirtualKey.ESCAPE -> KeyEvent.KEYCODE_ESCAPE
    VirtualKey.SPACE -> KeyEvent.KEYCODE_SPACE
    VirtualKey.TAB -> KeyEvent.KEYCODE_TAB
    VirtualKey.SHIFT -> KeyEvent.KEYCODE_SHIFT_LEFT
    VirtualKey.CONTROL -> KeyEvent.KEYCODE_CTRL_LEFT
    VirtualKey.ALT -> KeyEvent.KEYCODE_ALT_LEFT
    VirtualKey.ARROW_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
    VirtualKey.ARROW_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
    VirtualKey.ARROW_UP -> KeyEvent.KEYCODE_DPAD_UP
    VirtualKey.ARROW_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
    VirtualKey.PAGE_UP -> KeyEvent.KEYCODE_PAGE_UP
    VirtualKey.PAGE_DOWN -> KeyEvent.KEYCODE_PAGE_DOWN
    VirtualKey.BACKSPACE -> KeyEvent.KEYCODE_DEL
    VirtualKey.LETTER_A -> KeyEvent.KEYCODE_A
    VirtualKey.LETTER_B -> KeyEvent.KEYCODE_B
    VirtualKey.LETTER_C -> KeyEvent.KEYCODE_C
    VirtualKey.LETTER_D -> KeyEvent.KEYCODE_D
    VirtualKey.LETTER_E -> KeyEvent.KEYCODE_E
    VirtualKey.LETTER_F -> KeyEvent.KEYCODE_F
    VirtualKey.LETTER_Q -> KeyEvent.KEYCODE_Q
    VirtualKey.LETTER_R -> KeyEvent.KEYCODE_R
    VirtualKey.LETTER_S -> KeyEvent.KEYCODE_S
    VirtualKey.LETTER_W -> KeyEvent.KEYCODE_W
    VirtualKey.LETTER_X -> KeyEvent.KEYCODE_X
    VirtualKey.LETTER_Z -> KeyEvent.KEYCODE_Z
}
