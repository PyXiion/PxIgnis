# Common mistakes in PxIgnis builds

When a result looks wrong, start with the layer that can explain the symptom. These checks cover common mistakes when writing scripts, assembling assets, or verifying them with PxDev.

| Mistake | Check or fix |
|---|---|
| Editing a generated rig Lua file or one exported model | Find the authored file and rebuild the Lua rig and pack assets together. Confirm the client actually activated that ZIP. |
| Treating Planefall helpers as PxIgnis APIs | Check the stubs and the require path. Planefall owns its rig mixer and marker callbacks. Planefall rig keys use degrees, while `core:display` timeline rotations use radians. |
| Rotating a limb around the wrong point, or fixing it only at world origin | Keep the mesh relative to its joint. Check an authored landmark from a translated and rotated rig. A local-to-world round trip can pass with the same wrong offset both ways. |
| Restarting an idle or walk clip every update, or letting two timers write the same joints | Preserve playback time when the clip stays the same. Blend into one final pose or stop the old writer before starting the new clip. |
| A large rotation goes backwards on the client | Insert intermediate keys so each interpolated turn follows the intended short arc. Inspect the moving client frame between keys. |
| Assuming a display changes collision or can take damage | Verify against the real carrier or host block. For a click outside its bounds, use a separate interaction display or an explicit hit test. |
| Setting a carrier flag by command and assuming it worked because Lua kept running | Inspect both return values of `mc.execute` and verify the resulting flag or behavior. Prefer a typed property such as `mob.noAi` where available. |
| A telegraphed attack hurts players outside the painted area | Compare warning and damage geometry at the same coordinates. Test an edge, an exit after windup starts, and an intended hit. |
| A hit is skipped, repeats, or still lands after interruption | Test a tick step that crosses impact, two updates after impact, and cancellation during windup. Use per-hit state and clear tasks and effects when the attack ends. |
| A mob or effect survives room reset or reload | Close the encounter and check both world entities and virtual display handles. A world entity query cannot find a packet-only display. |
| A test passes with direct server calls while the player interaction is broken | Use the normal client action once. Assert the server effect and inspect the actual player view when the change has visible feedback. |

See [regression examples](regressions.md) for focused checks on aiming, clearance and transitions.
