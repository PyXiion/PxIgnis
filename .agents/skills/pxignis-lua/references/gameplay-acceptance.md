# Check gameplay with PxDev

Start a managed client in the world you want to test. For multiplayer, use a dedicated home and join each client to it. See [PxDev setup](pxdev-workbench.md#choose-a-world-and-home).

1. Put the starting state in a setup chunk. Use the client's ordinary input to perform the action.
2. Run the input once in a [scenario](pxdev-workbench.md#verify-one-input-with-a-scenario). Use a separate read-only check to compare the authoritative state against the expected result.
3. Capture the affected player's view when the action should produce visible feedback. For per-player behavior, inspect each affected client's state and view.

For a UI3D button, establish the initial score, press the button through the client and check that the score increased by exactly one. If you are reproducing a specific defect, see [regression examples](regressions.md) for ways to choose an assertion.
