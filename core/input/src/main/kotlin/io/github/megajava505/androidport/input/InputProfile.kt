package io.github.megajava505.androidport.input

const val INPUT_PROFILE_SCHEMA_VERSION = 1

enum class InputControlKind(val wireValue: String) {
    BUTTON("button"),
    DPAD("dpad"),
    STICK("stick"),
    TOUCHPAD("touchpad"),
}

enum class InputTrigger(val wireValue: String) {
    PRESS("press"),
    RELEASE("release"),
    TAP("tap"),
    LONG_PRESS("long-press"),
    MOVE_LEFT("move-left"),
    MOVE_RIGHT("move-right"),
    MOVE_UP("move-up"),
    MOVE_DOWN("move-down"),
    MOVE_X("move-x"),
    MOVE_Y("move-y"),
}

enum class VirtualKey(val wireValue: String) {
    ENTER("enter"),
    ESCAPE("escape"),
    SPACE("space"),
    TAB("tab"),
    SHIFT("shift"),
    CONTROL("control"),
    ALT("alt"),
    ARROW_LEFT("arrow-left"),
    ARROW_RIGHT("arrow-right"),
    ARROW_UP("arrow-up"),
    ARROW_DOWN("arrow-down"),
    PAGE_UP("page-up"),
    PAGE_DOWN("page-down"),
    BACKSPACE("backspace"),
    LETTER_A("a"),
    LETTER_B("b"),
    LETTER_C("c"),
    LETTER_D("d"),
    LETTER_E("e"),
    LETTER_F("f"),
    LETTER_Q("q"),
    LETTER_R("r"),
    LETTER_S("s"),
    LETTER_W("w"),
    LETTER_X("x"),
    LETTER_Z("z"),
}

enum class VirtualMouseButton(val wireValue: String) {
    LEFT("left"),
    RIGHT("right"),
    MIDDLE("middle"),
}

enum class VirtualGamepadButton(val wireValue: String) {
    A("a"),
    B("b"),
    X("x"),
    Y("y"),
    LEFT_BUMPER("left-bumper"),
    RIGHT_BUMPER("right-bumper"),
    START("start"),
    SELECT("select"),
}

enum class VirtualAxis(val wireValue: String) {
    LEFT_X("left-x"),
    LEFT_Y("left-y"),
    RIGHT_X("right-x"),
    RIGHT_Y("right-y"),
    MOUSE_X("mouse-x"),
    MOUSE_Y("mouse-y"),
    SCROLL_X("scroll-x"),
    SCROLL_Y("scroll-y"),
}

sealed interface VirtualInputAction {
    data class Key(val key: VirtualKey) : VirtualInputAction
    data class MouseButton(val button: VirtualMouseButton) : VirtualInputAction
    data class GamepadButton(val button: VirtualGamepadButton) : VirtualInputAction
    data class Axis(val axis: VirtualAxis, val scale: Float = 1f) : VirtualInputAction
    data object OpenKeyboard : VirtualInputAction
}

data class InputBinding(
    val trigger: InputTrigger,
    val action: VirtualInputAction,
)

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}

data class InputControl(
    val controlId: String,
    val kind: InputControlKind,
    val bounds: NormalizedRect,
    val label: String,
    val opacity: Float = 0.65f,
    val bindings: List<InputBinding>,
)

data class InputProfile(
    val schemaVersion: Int,
    val profileId: String,
    val displayName: String,
    val controls: List<InputControl>,
)

data class InputProfileViolation(
    val path: String,
    val code: String,
    val detail: String,
)

object InputProfileValidator {
    private val identifier = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")

    fun validate(profile: InputProfile): List<InputProfileViolation> = buildList {
        if (profile.schemaVersion != INPUT_PROFILE_SCHEMA_VERSION) {
            add("schemaVersion", "unsupported-version", "expected $INPUT_PROFILE_SCHEMA_VERSION")
        }
        if (!identifier.matches(profile.profileId)) add("profileId", "invalid-id", "invalid profile ID")
        if (profile.displayName.isBlank() || profile.displayName.length > 80) {
            add("displayName", "invalid-name", "must contain 1 to 80 characters")
        }
        if (profile.controls.isEmpty() || profile.controls.size > MAX_CONTROLS) {
            add("controls", "invalid-count", "must contain 1 to $MAX_CONTROLS controls")
        }
        val ids = hashSetOf<String>()
        profile.controls.forEachIndexed { index, control ->
            val prefix = "controls[$index]"
            if (!identifier.matches(control.controlId)) add("$prefix.controlId", "invalid-id", "invalid control ID")
            if (!ids.add(control.controlId)) add("$prefix.controlId", "duplicate", "control IDs must be unique")
            validateBounds("$prefix.bounds", control.bounds)
            if (control.label.length > MAX_LABEL_LENGTH || '\u0000' in control.label) {
                add("$prefix.label", "invalid-label", "label is too long or contains NUL")
            }
            if (!control.opacity.isFinite() || control.opacity !in MIN_OPACITY..1f) {
                add("$prefix.opacity", "invalid-opacity", "opacity must be between $MIN_OPACITY and 1")
            }
            if (control.bindings.isEmpty() || control.bindings.size > MAX_BINDINGS) {
                add("$prefix.bindings", "invalid-count", "must contain 1 to $MAX_BINDINGS bindings")
            }
            control.bindings.forEachIndexed { bindingIndex, binding ->
                validateBinding("$prefix.bindings[$bindingIndex]", control.kind, binding)
            }
        }
    }

    private fun MutableList<InputProfileViolation>.validateBounds(path: String, bounds: NormalizedRect) {
        val values = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom)
        if (values.any { !it.isFinite() || it !in 0f..1f }) {
            add(path, "outside-canvas", "all coordinates must be finite values between 0 and 1")
        } else if (bounds.left >= bounds.right || bounds.top >= bounds.bottom) {
            add(path, "empty-rectangle", "left/top must be smaller than right/bottom")
        }
    }

    private fun MutableList<InputProfileViolation>.validateBinding(
        path: String,
        kind: InputControlKind,
        binding: InputBinding,
    ) {
        if (binding.action is VirtualInputAction.Axis) {
            if (!binding.action.scale.isFinite() || binding.action.scale !in -MAX_AXIS_SCALE..MAX_AXIS_SCALE) {
                add("$path.action.scale", "invalid-scale", "axis scale is outside the supported range")
            }
            if (binding.trigger !in setOf(InputTrigger.MOVE_X, InputTrigger.MOVE_Y)) {
                add(path, "axis-trigger", "axis actions require move-x or move-y")
            }
        } else if (binding.trigger in setOf(InputTrigger.MOVE_X, InputTrigger.MOVE_Y)) {
            add(path, "non-axis-trigger", "move-x and move-y require an axis action")
        }
        if (kind == InputControlKind.BUTTON && binding.trigger in DIRECTIONAL_TRIGGERS) {
            add(path, "button-direction", "button controls cannot use directional triggers")
        }
    }

    private fun MutableList<InputProfileViolation>.add(path: String, code: String, detail: String) {
        add(InputProfileViolation(path, code, detail))
    }

    private const val MAX_CONTROLS = 64
    private const val MAX_BINDINGS = 16
    private const val MAX_LABEL_LENGTH = 32
    private const val MIN_OPACITY = 0.05f
    private const val MAX_AXIS_SCALE = 10f
    private val DIRECTIONAL_TRIGGERS = setOf(
        InputTrigger.MOVE_LEFT,
        InputTrigger.MOVE_RIGHT,
        InputTrigger.MOVE_UP,
        InputTrigger.MOVE_DOWN,
    )
}
