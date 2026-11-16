# Event model

What `mc.on` / `region:on` do and why. The user-facing reference is `site/src/content/docs/reference/events.md`.

## Problems with the 0.17 model

- **Fail-open.** `fireWithResults` skipped a handler that threw, and callers only looked for a `false` result. A
  whitelist on `player_join_init` or a protection handler that crashed let the action through.
- **Cancellation did not stop anything.** Every handler ran and the decision was taken afterwards, so a reward
  handler paid for a block that a protection handler refused, with no way to know.
- **Order = file names.** Handlers ran in registration order, i.e. alphabetical file order.
- **Positional arguments.** Fields could only be appended; events with the same name had different signatures
  (global `player_death(entity, type, amount)` vs region `player_death(entity, source)`); damage was split into four
  overlapping events.
- **No name check.** `mc.on("player_joim", ...)` silently never fired.
- **Throttle** existed only on `region:on`, was ignored for cancellable events, and only counted down on ticks that
  had a `tick` handler.

## Design

- **One event table per event** (`e`). Fields are named, so events can grow without breaking handlers. The table is
  built only when someone listens (`EventBus.post(name) { fill }`), so hot events (`player.move`, `tick`) cost a map
  lookup when unused.
- **A cancelled client action resends the state it would have changed.** `player.drop`, `player.container_click` and
  `player.held_slot` send the server's copy of the stack, the menu or the held slot back, so the client's prediction is
  corrected at once.
- **`e:cancel(reason?)` / `e.cancelled`.** State lives in the table, so a later handler can read it and (with
  `receiveCancelled`) reset it. The reason doubles as the kick message for `player.login`.
- **Cancelled events skip handlers by default.** The common case is "protect, then react"; a reaction to something
  that did not happen is the bug. Observers opt in with `receiveCancelled = true` (the opposite of Bukkit's
  `ignoreCancelled`, whose default is the surprising one).
- **Numeric priorities, higher first**, with aliases `lowest/low/normal/high/highest` = -200/-100/0/100/200. Numbers
  leave room between the aliases; "higher runs first" reads naturally with skip-when-cancelled: checks go high,
  ordinary handlers at 0, observers low. Ties keep registration order (stable insert).
- **Fail closed** for built-in cancellable events: a throwing handler cancels the event and the error is reported.
  Custom events (`mc.emit`) are not cancelled by errors: they are mostly notifications, and one broken listener
  should not silence the others.
- **Async handlers** return to the dispatcher at their first yield. Anything they do afterwards is too late to
  affect the event, so `e:cancel()` on a finished event throws instead of silently doing nothing.
- **Names.** Built-in events use `category.action` (`player.join`, `block.break`, `entity.hurt`); lifecycle events
  keep their names (`init`, `tick`, ...) since they had no arguments and an extra `e` argument breaks nothing.
  Region events drop the prefix (`enter`, `leave`, `move`, `death`). Damage is two events: `entity.hurt` (before,
  cancellable) and `entity.damaged` (after); `e.player` is set when the entity is a player instead of separate
  `player_*` variants.
- **Unknown names are errors.** `on` accepts a built-in name of its bus (global or region) or a custom name
  `ns:name`; anything else throws, with the closest built-in name as a hint (Levenshtein, `_` = `.`). A warning was
  tried first and was easy to miss: the handler was registered and never ran. Requiring a namespace for custom events
  is what makes the check possible, since a bare unknown name is then always a mistake. `mc.emit` applies the same
  rule and also refuses built-in names (it would deliver positional args to handlers expecting `e`).
- **No compatibility layer.** Names are not aliased: the project is pre-1.0,
  and views that rebuilt positional arguments doubled the dispatch paths.
- **Throttle** uses a clock (the bus's own tick counter, or `RegionManager.ticks` for regions) instead of
  per-handler countdowns, so it works whatever else is registered.

## Not done

- Mutable fields: `e.amount` in `entity.hurt` is read back after dispatch (`amount <= 0` cancels). Other mutable
  fields (for example `e.message` in `player.chat`) are not implemented.
- Each handler call still creates a `LuaThread`. Reusing threads for handlers that finish without yielding would cut
  allocation on hot events.
