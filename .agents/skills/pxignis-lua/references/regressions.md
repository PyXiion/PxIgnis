# Regression cases

Pick a case that exercises the player-visible failure. Keep its scene and acceptance rule fixed across the before/after run. Record the target, measured value, tolerance and relevant frame or tick, and show the old build fails for the intended reason when the baseline is available.

| Failure pattern | Regression that can fail |
|---|---|
| Head looks toward the hand while the aim test passes | Aim the head and hand at separate semantic markers. Use the authored mask axis and distance/angle to the face target. Move the arm target alone as a negative control. Check front and profile frames in both ordinary gameplay and scripted motion if both are affected. |
| A limb disappears only when playing away from the origin | Repeat the same local rig at positive and negative map/world offsets with a rotated root. Assert a known world landmark in each case, then check model visibility while moving. An origin-only test or a round trip alone is insufficient. |
| A foot slides or a hand enters a surface | Sample the actual sole/hand bounds and contact point against the surface throughout the support or contact window. Check stable world support, swept clearance and the client's interpolated movement. Report the remaining penetration against the chosen tolerance. |
| A rotation clip snaps a limb or a prop disappears in a handoff | Verify unaffected local channels, world attachment points and visibility before, during and after the transition. Stop with an update already queued, advance the scheduler and check that no stale pose is applied. |
| Hover works through the right surface but click uses another | Use the same rotated panel and eye ray with a blocked and an unblocked path. Observe hover and assert the server-side count after one real click. Repeat with a second viewer, disabled state and alternate action where relevant. |
| A one-shot scene is spent offscreen or its cause is unreadable | Approach facing away, then reveal it normally. Verify it has not been consumed too early. In continuous footage, identify the cause before the reaction and verify the full recovery into ordinary input. |
| Screenshot shows old assets after a ZIP was copied | Compare the source hash with the startup receipt's active pack ID, then inspect a distinctive asset from the actual player view after joining. Capture two clients if assets are part of multiplayer acceptance. |
| Rejected input leaves partial state or cleanup leaks resources | Snapshot observable state, inject the invalid part at the public boundary, then assert no partial update. Cancel, leave or reload and run again; compare world state and live resources where applicable. |

For a small change, one strong positive and one targeted negative check may be enough. Do not turn every row into a mandatory suite. If the original build, capture or setup is missing, call the test a prospective check and say which baseline you could not run. Never treat a crash, timeout or unrelated assertion as proof of the target bug.
