package io.github.megajava505.androidport.input

object DefaultInputProfiles {
    val rpgMaker = InputProfile(
        schemaVersion = INPUT_PROFILE_SCHEMA_VERSION,
        profileId = "rpg-maker.default",
        displayName = "RPG Maker touch controls",
        controls = listOf(
            InputControl(
                controlId = "movement",
                kind = InputControlKind.DPAD,
                bounds = NormalizedRect(0.03f, 0.55f, 0.35f, 0.95f),
                label = "D-pad",
                bindings = listOf(
                    InputBinding(InputTrigger.MOVE_LEFT, VirtualInputAction.Key(VirtualKey.ARROW_LEFT)),
                    InputBinding(InputTrigger.MOVE_RIGHT, VirtualInputAction.Key(VirtualKey.ARROW_RIGHT)),
                    InputBinding(InputTrigger.MOVE_UP, VirtualInputAction.Key(VirtualKey.ARROW_UP)),
                    InputBinding(InputTrigger.MOVE_DOWN, VirtualInputAction.Key(VirtualKey.ARROW_DOWN)),
                ),
            ),
            keyButton("confirm", "OK", NormalizedRect(0.79f, 0.62f, 0.97f, 0.84f), VirtualKey.ENTER),
            keyButton("cancel", "Back", NormalizedRect(0.62f, 0.76f, 0.80f, 0.96f), VirtualKey.ESCAPE),
            keyButton("page-up", "Q", NormalizedRect(0.02f, 0.05f, 0.16f, 0.19f), VirtualKey.PAGE_UP),
            keyButton("page-down", "W", NormalizedRect(0.84f, 0.05f, 0.98f, 0.19f), VirtualKey.PAGE_DOWN),
        ),
    )

    val visualNovel = InputProfile(
        schemaVersion = INPUT_PROFILE_SCHEMA_VERSION,
        profileId = "visual-novel.default",
        displayName = "Visual novel touch controls",
        controls = listOf(
            keyButton("advance", "Next", NormalizedRect(0.72f, 0.70f, 0.98f, 0.97f), VirtualKey.ENTER),
            keyButton("back", "Back", NormalizedRect(0.02f, 0.76f, 0.20f, 0.96f), VirtualKey.ESCAPE),
            keyButton("history", "History", NormalizedRect(0.02f, 0.05f, 0.20f, 0.19f), VirtualKey.PAGE_UP),
            InputControl(
                controlId = "keyboard",
                kind = InputControlKind.BUTTON,
                bounds = NormalizedRect(0.82f, 0.05f, 0.98f, 0.19f),
                label = "Keyboard",
                bindings = listOf(InputBinding(InputTrigger.TAP, VirtualInputAction.OpenKeyboard)),
            ),
        ),
    )

    val mouseKeyboard = InputProfile(
        schemaVersion = INPUT_PROFILE_SCHEMA_VERSION,
        profileId = "desktop.mouse-keyboard",
        displayName = "Desktop mouse and keyboard",
        controls = listOf(
            InputControl(
                controlId = "touchpad",
                kind = InputControlKind.TOUCHPAD,
                bounds = NormalizedRect(0.02f, 0.05f, 0.72f, 0.82f),
                label = "Touchpad",
                opacity = 0.15f,
                bindings = listOf(
                    InputBinding(InputTrigger.MOVE_X, VirtualInputAction.Axis(VirtualAxis.MOUSE_X, 1.5f)),
                    InputBinding(InputTrigger.MOVE_Y, VirtualInputAction.Axis(VirtualAxis.MOUSE_Y, 1.5f)),
                    InputBinding(InputTrigger.TAP, VirtualInputAction.MouseButton(VirtualMouseButton.LEFT)),
                ),
            ),
            mouseButton("mouse-left", "L", NormalizedRect(0.74f, 0.66f, 0.86f, 0.84f), VirtualMouseButton.LEFT),
            mouseButton("mouse-right", "R", NormalizedRect(0.87f, 0.66f, 0.99f, 0.84f), VirtualMouseButton.RIGHT),
            InputControl(
                controlId = "keyboard",
                kind = InputControlKind.BUTTON,
                bounds = NormalizedRect(0.82f, 0.05f, 0.98f, 0.19f),
                label = "Keyboard",
                bindings = listOf(InputBinding(InputTrigger.TAP, VirtualInputAction.OpenKeyboard)),
            ),
        ),
    )

    private fun keyButton(
        id: String,
        label: String,
        bounds: NormalizedRect,
        key: VirtualKey,
    ) = InputControl(
        controlId = id,
        kind = InputControlKind.BUTTON,
        bounds = bounds,
        label = label,
        bindings = listOf(
            InputBinding(InputTrigger.PRESS, VirtualInputAction.Key(key)),
            InputBinding(InputTrigger.RELEASE, VirtualInputAction.Key(key)),
        ),
    )

    private fun mouseButton(
        id: String,
        label: String,
        bounds: NormalizedRect,
        button: VirtualMouseButton,
    ) = InputControl(
        controlId = id,
        kind = InputControlKind.BUTTON,
        bounds = bounds,
        label = label,
        bindings = listOf(
            InputBinding(InputTrigger.PRESS, VirtualInputAction.MouseButton(button)),
            InputBinding(InputTrigger.RELEASE, VirtualInputAction.MouseButton(button)),
        ),
    )
}
