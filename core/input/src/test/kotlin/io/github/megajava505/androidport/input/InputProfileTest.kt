package io.github.megajava505.androidport.input

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputProfileTest {
    @Test
    fun `built in profiles satisfy schema v1`() {
        val profiles = listOf(
            DefaultInputProfiles.rpgMaker,
            DefaultInputProfiles.visualNovel,
            DefaultInputProfiles.mouseKeyboard,
        )

        profiles.forEach { profile ->
            assertEquals(emptyList(), InputProfileValidator.validate(profile), profile.profileId)
        }
    }

    @Test
    fun `hit test gives precedence to the last visible control`() {
        val bottom = button("bottom", NormalizedRect(0f, 0f, 1f, 1f))
        val top = button("top", NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f))
        val profile = InputProfile(1, "test.profile", "Test", listOf(bottom, top))

        assertEquals("top", InputLayoutEngine.hitTest(profile, 0.5f, 0.5f)?.controlId)
        assertEquals("bottom", InputLayoutEngine.hitTest(profile, 0.1f, 0.1f)?.controlId)
        assertNull(InputLayoutEngine.hitTest(profile, 2f, 0.5f))
    }

    @Test
    fun `dpad emits only the dominant direction`() {
        val dpad = DefaultInputProfiles.rpgMaker.controls.first { it.kind == InputControlKind.DPAD }

        assertEquals(
            listOf(VirtualInputAction.Key(VirtualKey.ARROW_LEFT)),
            InputLayoutEngine.directionalActions(dpad, -0.8f, 0.2f),
        )
        assertEquals(
            listOf(VirtualInputAction.Key(VirtualKey.ARROW_DOWN)),
            InputLayoutEngine.directionalActions(dpad, 0.1f, 0.9f),
        )
        assertTrue(InputLayoutEngine.directionalActions(dpad, 0.1f, 0.1f).isEmpty())
    }

    @Test
    fun `axis mapper clamps values and applies dead zone`() {
        val touchpad = DefaultInputProfiles.mouseKeyboard.controls.first { it.kind == InputControlKind.TOUCHPAD }

        val centered = InputLayoutEngine.axisActions(touchpad, 0.02f, -0.02f)
        val moved = InputLayoutEngine.axisActions(touchpad, 0.9f, -0.9f)

        assertTrue(centered.all { it.value == 0f })
        assertTrue(moved.all { it.value in -1f..1f })
        assertEquals(1f, moved.first { it.action.axis == VirtualAxis.MOUSE_X }.value)
        assertEquals(-1f, moved.first { it.action.axis == VirtualAxis.MOUSE_Y }.value)
    }

    @Test
    fun `validator rejects unsafe geometry and incompatible button trigger`() {
        val invalid = InputProfile(
            schemaVersion = INPUT_PROFILE_SCHEMA_VERSION,
            profileId = "test.profile",
            displayName = "Test",
            controls = listOf(
                InputControl(
                    controlId = "bad-button",
                    kind = InputControlKind.BUTTON,
                    bounds = NormalizedRect(-0.1f, 0f, 0f, 1f),
                    label = "Bad",
                    bindings = listOf(
                        InputBinding(InputTrigger.MOVE_LEFT, VirtualInputAction.Key(VirtualKey.ARROW_LEFT)),
                    ),
                ),
            ),
        )

        val violations = InputProfileValidator.validate(invalid)

        assertTrue(violations.any { it.code == "outside-canvas" })
        assertTrue(violations.any { it.code == "button-direction" })
    }

    private fun button(id: String, bounds: NormalizedRect) = InputControl(
        controlId = id,
        kind = InputControlKind.BUTTON,
        bounds = bounds,
        label = id,
        bindings = listOf(InputBinding(InputTrigger.TAP, VirtualInputAction.Key(VirtualKey.ENTER))),
    )
}
