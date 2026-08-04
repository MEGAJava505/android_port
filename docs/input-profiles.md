# Input profiles

Input profile schema version 1 is shared by specialized and future Windows-compatible runtimes. Coordinates are normalized to the current game viewport, so one profile can be laid out on different screen sizes and orientations.

The platform-independent `core:input` module validates profiles and resolves hit targets, D-pad direction and analog dead zones. Android runtime adapters translate the resulting virtual actions into their native input path. The initial Web adapter emits ordinary `KeyEvent` objects to WebView and does not expose a JavaScript bridge.

Built-in profiles currently cover RPG Maker MV/MZ, visual novels, and a desktop mouse/keyboard shape for later Wine integration. A profile referenced by a compatibility recipe remains data; it cannot run code or change runtime permissions.

The schema is frozen at `schemas/input-profile-v1.schema.json`. A future editor can create per-game profiles without changing this contract.
