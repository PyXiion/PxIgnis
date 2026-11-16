# ui3d: in-world 3D UI panels

Design rationale for `core:ui3d`. The API is documented in `site/src/content/docs/libraries/ui3d/`.

## Visuals

Panels are drawn with virtual displays from `world:display`: text quads for rectangles, text displays for labels and
glyph icons, item displays for 3D icons. The displays exist only as packets, are sent per viewer, and are batched once
per tick. Icons are glyphs inside a text component (an `object` or font component), so an icon costs no extra
display and can sit inline in a line of text; `model = true` opts into a real item display.

## Input

Input combines two mechanisms.

**Hover** is computed every tick for each viewer:

1. Cast the ray `entity.eyePos` + `entity.dir` against the panel plane.
2. Convert the hit point to panel-local coordinates and find the widget under it.
3. Only if the plane was hit, run a block raycast (`world:raycast`) from the eye to the hit point. A block in between
   means no hover, so players cannot hover through walls.

**Click** goes through one interaction display (the "shield") that covers the whole panel. Its `onClick` and
`onAttack` events tell us which player clicked; the same ray math then picks the widget. Interaction boxes are
axis-aligned, so per-button boxes would not line up with buttons on a rotated panel. One shield covering the panel
works at any orientation: the ray picks the widget.

`entity.eyePos` (core, read-only) is `Entity.getEyePosition()`. It is correct for any entity type and pose.

## Layout and geometry

A panel is a declarative tree with a small pure layout engine (`ui.layout`), a frame (`ui.frame`) that maps layout
coordinates to the world, and a ray projection (`ui.project`). They take no Minecraft objects, so they are unit
tested without a server. The tree is plain descriptors until `ui.panel` instantiates it.

## Reactivity

Props are bound individually: a `Ref` watches one prop and updates just that widget; a function becomes a
`ref.computed`, which records the refs it reads and re-runs when one changes. The tree is never diffed. Structure
changes go through `ui.show` and `ui.each`. `ui.show` rebuilds its subtree; `ui.each` keeps the subtree of every key that stays and builds only new keys. Both flatten into the parent layout.
Every watch returns a disconnect function, and each node keeps its own, so disposing a panel needs no diff.

Text uses the `core:format` template language (`{name}` placeholders over an `args` table), so a sidebar line, a
hologram line and a ui3d label share one syntax and one reactive implementation.

## Styles and animation

A theme maps style names to base values plus `hover`, `press` and `disabled` overrides. Scale and z lift animate on the
client through `interp`; colour changes from hover and press interpolate in the same step, so each display gets one
`interp` per tick.

Hover and press looks are per viewer: an overlay display that only the player concerned sees (a per-player panel restyles its own widget). A sound plays to that player with `Player:playSound`.

## Per-player trees

`ui.panel{...}(function(player) return tree end)` builds a separate tree for each viewer within range, so a widget can
show player-specific values without per-viewer overlays.

## Lists and the hotbar wheel

A list is a column of the rows of a window: one keyed `ui.each` over `items[offset + 1 .. offset + rows]`. Scrolling by
one row builds one row and removes one; the rows that stay keep their nodes. The offset is a Ref the list clamps itself.

The wheel is a `player.held_slot` handler that the module registers when the first list is built in a Lua state. It
cancels a one-slot step over a list and scrolls it instead. The list is found by the view ray and a rectangle lookup in
the geometry, not by `ui.hit`, since a list is not interactive. Cancelling resends the held slot
(`ClientboundSetHeldSlotPacket`), the same way a cancelled drop or container click resends its state.

## Possible extensions

- A mapcanvas pixel layer on the panel plane. Input still uses the shield and the ray.
- Panels attached to entities, or following the player's view.
