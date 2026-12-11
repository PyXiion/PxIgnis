---
title: Changelog
description: Release history for PxIgnis.
---

## Unreleased

### Breaking

- **`display.quat` and `display.mat` are removed.** Quaternion and matrix math moves to the global
  `quat(x, y, z, w)` constructor and the `math.quat` / `math.mat` tables. Plain `{x=, y=, z=, w=}`
  quaternion tables stay valid everywhere. See [Math](/reference/math-api).

- **Display transforms normalize rotation quaternions.** Use the scale field `s` to scale the display.

- **Display rig timeline tracks require TRS node transforms.** For a node animated by `display.play`, use a
  `{ t, l, s, r }` transform table. Rig nodes with raw matrices cannot be timeline targets.

- **PxDev uses managed environments and a Lua workbench.** Use `server start` and `client start/join/open` for
  lifecycle, and `run` or `repl` with `ext:pxdev` for gameplay and observations. The descriptor-based CLI is removed.

- **`register(syntax, handler, permission)` is removed.** Commands are described by one table and handlers read
  `ctx.args.<name>` instead of positional parameters. A command is player-only unless it sets `anySource = true`, and a `text` argument must be the last element of a
  syntax. See
  [docs/commands.md](https://github.com/PyXiion/PxIgnis/blob/main/docs/commands.md).

  ```lua
  -- before
  register("kick <target:player> [<reason:text>]", function(ctx, target, reason) ... end, "px.ignis.mod")
  -- after
  register { "kick <target:player> [<reason:text>]", permission = "px.ignis.mod",
    run = function(ctx) local target, reason = ctx.args.target, ctx.args.reason end }
  ```
- **The `float` command argument type is removed.** Use `double`; `int(min,max)` and `double(min,max)` take ranges.
- **`ui.text` and `ui.button` take `core:format` templates, not `string.format`.** Every string in the content is a
  template, so literal braces are written `{{` and `}}`. A Ref or function as the content is shown as it is.

  ```lua
  -- before
  ui.text("HP: %s", hp)
  -- after
  ui.text("HP: {hp}", { hp = hp })
  ui.text { "HP: {hp}", args = { hp = hp } }
  ```
- **`core:format` docs and stubs match the code.** `format(template)` returns `render(args)`, and the broadcast helper
  is `format.broadcast(template)`, not `broadcastFormat`. `core:simple` is used as `simple.register(...)` with the
  player available as `p`.

  ```lua
  -- before
  local fireball = broadcastFormat("*{p.name} throws a fireball at {t.name}*")
  -- after
  local fireball = format.broadcast("*{p.name} throws a fireball at {t.name}*")
  ```
- **`core:format` placeholders unwrap Refs and functions.** A path segment that is a Ref or function is read, so a Ref
  or function held in `args` shows its value instead of `table: 0x...`.

  ```lua
  -- before: "Kills: table: 0x..."
  -- after:  "Kills: 3"
  format("Kills: {kills}")({ kills = ref.new(3) })
  ```
- **`core:ref` is implemented in Kotlin.** Effects, computed refs and bindings end on script reload, and ref tables no
  longer expose `value` and `watchers` fields.

  ```lua
  -- before
  print(hp.value)
  -- after
  print(hp:get())
  ```

- **The `hover` and `press` modes of `core:ui3d` are removed.** Hover and press looks are always per viewer: a player sees
  them on an overlay of their own (a per-player panel restyles its own widget), and sounds play to that player. The
  `hover` and `press` options of `ui.panel` and the `hover` and `press` props of widgets are gone.

  ```lua
  -- before
  ui.panel { at = pos, hover = "shared", press = "shared" } { ui.button "Go" }
  -- after
  ui.panel { at = pos } { ui.button "Go" }
  ```
- **`ui.icon` takes a theme icon name positionally.** A string with `:` is no longer an item id. Items are `ui.item`
  and heads are `ui.head`.

  ```lua
  -- before
  ui.icon "minecraft:diamond"
  ui.icon { head = player }
  -- after
  ui.item "minecraft:diamond"
  ui.head(player)
  ```
- **The toggle has no `press` style state.** Its press look never showed. The built-in `toggle` style keeps `hover` and
  `disabled`, and the press sound.
- **`ui.each` takes a key function.** `ui.each(list, keyFn, fn)`: `keyFn(item, index)` gives the key of each entry, and
  `fn` builds the node of a key once. The two-argument form is removed.

  ```lua
  -- before
  ui.each(names, function(name) return ui.text(name) end)
  -- after
  ui.each(names, function(name) return name end, function(name) return ui.text(name) end)
  ```

### Added

- **`ui.text { wrap = true, maxLines = n }`**: word wrap for ui3d text to the width the layout offers the node, with
  `"\n"` breaks, long-word splitting and a `…` on the last line when `maxLines` cuts. Wrapped text sizes `col`, `row`
  and `ui.list` rows by its line count and re-wraps when its `Ref` changes. `ui.wrapText` is the pure function. See
  [Text](/libraries/ui3d/text#wrapping).
- **Text width uses the vanilla font's glyph advances** instead of 6 px per character (about 7% narrower on typical
  Russian text), for all ui3d text. The table is generated by `tools/gen_ui3d_widths.py`.
- **`register { ... }` command table.** The syntax string is the first element, everything else is a named field
  (`run`, `description`, `permission`, `aliases`, `cooldown`, `anySource`, `suggest`). Arguments are `ctx.args.<name>`; omitted
  optionals are `nil`. See [docs/commands.md](https://github.com/PyXiion/PxIgnis/blob/main/docs/commands.md).

  ```lua
  register { "give <target:player> <count:int(1,64)>", permission = "px.ignis.admin",
    run = function(ctx) ctx.args.target:sendMessage("x" .. ctx.args.count) end }
  ```
- **Command handles and subcommands.** `register` returns a handle; `handle:sub { ... }` adds a subcommand (nested
  too) that inherits `permission`, `cooldown`, `anySource` and the parent's aliases. Each handle checks its own
  permission, so an open subcommand does not open its restricted parent.

  ```lua
  local arena = register { "arena", permission = "px.ignis.admin", aliases = { "a" } }
  arena:sub { "pos1", run = function(ctx) ... end }
  arena:sub { "join", permission = false, run = joinHandler }   -- /arena join, /a join: everyone
  ```
- **Generated command help.** A handle without `run` that has subcommands lists the subcommands the sender may use
  when typed bare. `description` is the text after each one.

  ```lua
  local arena = register { "arena" }
  arena:sub { "join", description = "Join the arena", run = joinHandler }
  -- /arena  ->  /arena join — Join the arena
  ```
- **`ctx:reply` and `ctx:fail`.** `ctx:reply(text)` sends to the command source. `ctx:fail(text)` ends the
  handler with a red message and command result 0 and refunds the cooldown; it is not a script error, also after an
  `async` yield.

  ```lua
  run = function(ctx)
    if not arenaOpen then ctx:fail("The arena is closed") end
    ctx:reply("Joined")
  end
  ```
- **Command options `aliases`, `cooldown`, `anySource`.** Aliases are extra root literals, `cooldown` is seconds per
  player and handle (cleared on reload), `anySource = true` lets sources without a player run the command (console,
  command block, function) and `ctx.player` is then `nil`.

  ```lua
  register { "ping", aliases = { "p" }, cooldown = 3, anySource = true,
    run = function(ctx) ctx:reply("pong") end }
  ```
- **Command `suggest`.** Completions per argument from a list, a `core:ref` Ref or a `function(ctx)`, evaluated when
  the player completes. A function gets the typed text as `ctx.typed` and filters itself; at most 100 entries are sent.

  ```lua
  local kits = ref.new({ "knight", "archer" })
  register { "kit <name:word>", suggest = { name = kits }, run = function(ctx) ... end }
  register { "warp <name:word>", suggest = { name = function(ctx) return db.searchWarps(ctx.typed, 20) end }, run = ... }
  ```
- **More argument types and ranges.** `players` and `entities` (Lua gets a list), `item`, `block`, `vec3`, `time`
  (ticks), `dimension`, `gamemode`, `uuid`, and `int(min,max)`, `double(min,max)`.

  ```lua
  register { "tp <who:players> <to:vec3>", run = function(ctx) for _, p in ipairs(ctx.args.who) do ... end end }
  ```
- **Registration-time command errors.** An unknown type or field, a bad or duplicate argument name, a conflict
  between registrations at one position, a required argument after an optional one, anything after a `text`
  argument, `aliases` on a subcommand and a reserved or taken root throw at load and register nothing; `register`
  and `sub` after load are errors too. Player-facing command messages are English.
- **Reactive sidebar and hologram text.** `sidebar.title`, `sidebar.lines`, `hologram.text` and `hologram.lines`
  accept Refs and functions (per line, or a Ref yielding a table of lines), and a change updates only its slot.
  `Sidebar` and `Hologram` also work as `ref.track` containers with `:watch(fn)`; reload, `destroy()` and owner
  disconnect end every binding. See [Sidebar](/reference/sidebar-api) and [Hologram](/reference/hologram-api).

  ```lua
  local players = ref.new(0)
  holo.text = format.computed("Online: {n}", { n = players })
  players:inc()   -- the text follows
  ```
- **Reactive boss bar, display and entity name.** Boss bar `title`, `progress`, `color` and `style`, display `text` and
  entity `customName` accept Refs and functions. All of them end on removal, disconnect and reload. See
  [BossBar](/reference/bossbar-api), [Display](/reference/display-api) and [Entity](/reference/entity-api).

  ```lua
  bar.title    = format.computed("Alive: {} · {}", { alive, timeLeft })
  bar.progress = function() return timer:get() / ROUND_TIME end
  label:set { text = format.computed("{} online", { online }) }
  mob.customName = format.computed("§c{} HP", { hp })
  ```
- **Persistent action bar.** `player.actionBar` is a slot (string, Ref or function) that is re-sent every 40 ticks
  while set, and it ends on disconnect and reload. `sendActionBar` stays a one-shot send. See
  [Player](/reference/player-api).

  ```lua
  player.actionBar = format.computed("Mana: {}", { mana })
  player.actionBar = nil
  ```
- **Positional placeholders.** `core:format` templates accept `{}` (the next positional arg) and `{N}` (`args[N]`).
  See [format](/libraries/format).

  ```lua
  format("{2} killed {1}")({ "Alex", "Steve" })   -- "Steve killed Alex"
  format("{}/{}")({ 3, 4 })                         -- "3/4"
  ```
- **`format.computed(template, args)`** returns a read-only computed string that follows the Refs its placeholders
  read; `{{` and `}}` escape braces. See [format](/libraries/format).

  ```lua
  local ref = require "core:ref"
  local kills = ref.new(0)
  player.sidebar = { lines = {
    format.computed("Kills: {kills} ({p.name})", { kills = kills, p = player }),
  }}
  kills:inc()   -- the sidebar line follows
  ```
- **Ref shortcuts.** `r:inc(n?)`, `r:dec(n?)`, `r:mul(n)`, `r:div(n)`, `r:append(s)` and `r:toggle()` are shortcuts for
  common `update` calls. They check the value type and raise a clear error on a mismatch. See [ref](/libraries/ref).

  ```lua
  local score, name, open = ref.new(0), ref.new("Ann"), ref.new(false)
  score:inc()          -- 1
  score:mul(10)        -- 10
  name:append("!")     -- "Ann!"
  open:toggle()        -- true
  ```
- **`style` is a bound prop of widgets.** It takes a name, a `Ref` or a function, like other props. A name that is neither
  the widget's kind nor a theme style is a script error, `ui3d: unknown style 'x'`, when it binds or changes.

  ```lua
  local skin = ref.new("danger")
  ui.button { "Exit", style = skin }
  ```
- **`ui.item` and `ui.head`.** Shorthands for `ui.icon { item = id }` and `ui.icon { head = player }`. Both take a props
  table whose first entry is the id or the player.

  ```lua
  ui.item "minecraft:diamond"
  ui.item { "minecraft:diamond", model = true, size = 0.3 }
  ui.head(player)
  ui.head { player, hat = false }
  ```

- **Keyed `ui.each`.** A key that stays in the list keeps its node, with its displays, bindings and hover state. Only new
  keys build nodes, keys that left are removed, and the children follow the list order. A duplicate key is a script error.
- **`player.held_slot` event.** Fires when the selected hotbar slot changes (number keys, the wheel), with `from` and `to`
  as slots 0-8. Cancelling keeps the slot and resends it to the client.

  ```lua
  mc.on("player.held_slot", function(e)
    if e.to == 4 then e:cancel() end   -- slot 5 is locked
  end)
  ```
- **`ui.list`: a window of rows over many items.** `rows` rows from the `scroll` Ref on, with `items` as a table, Ref or
  function. The offset is clamped to the items, and the hotbar wheel scrolls the list under the crosshair.

  ```lua
  local offset = ref.new(0)
  ui.list { rows = 5, items = players, scroll = offset, key = function(p) return p.id end,
    render = function(p) return ui.button(p.name) end }
  ```
- **`ui.scrollbar`: the position of a list in its items.** A track with a thumb, moved by the same `scroll` Ref.

  ```lua
  ui.scrollbar { scroll = offset, total = function() return #players:get() end, rows = 5 }
  ```

### Fixed

- **A style without `fg` draws in white.** Text and buttons with such a style failed to render (`hex(nil)`). `fg` now
  defaults to `0xFFFFFFFF`, the colour of the `text` style.
- **A panel whose build fails leaves nothing behind.** The shield display and the displays of the part already built stayed
  in the world.
- **A flat-layer total above `height` is refused even when the thicknesses overflow.** Two layers of
  `2147483647` blocks summed to a negative total, passed the check, and went into the data pack as a nonsense count.
- **`struct:save` cannot create folders outside the script root.** With a symlinked folder inside the root, the save was
  refused but the intermediate folders had already been made on the other side of the link.
- **`-2^63` in `mc.data` is written as an integer.** The integer range's lower bound sat one `double` step too high, so
  the value went into the file as `-9.2233720368547758E18` instead of `-9223372036854775808`.
- **A command whose variants fit in the 128 limit registers.** Choices behind optional arguments were counted into
  every prefix, so five optional two-way choices counted 192 paths instead of 63 and the command was refused.
- **A run-less command group with arguments no longer unregisters every script command.** When every command below it
  was also a group, building its help failed and registration never ran, leaving no script commands until the next
  successful reload.

## 0.20.0 — ui3d panels, core:ref, virtual displays (2026-11-15)

### Breaking

- **Slot numbers are 1-based everywhere.** `player:getItem(slot)`, `player:setItem(slot, item)`, `player.selectedSlot`
  and the `slot` argument of `onInventoryTick` templates used Minecraft's 0-based indices, while `inv:getItem`,
  `inv:setItem`, `container:onClick` and `player.container_click` were already 1-based. Now the whole API agrees:
  - Player inventory: 1–9 hotbar, 10–36 main, 37–40 armor (feet to head), 41 offhand.
  - `selectedSlot`: 1–9.
  - Equipment stays name-based (`player.mainhand`, `head`, …).

  To update a script, add 1 to any hard-coded 0-based slot and compare `selectedSlot` with a 1-based number. The
  conversion lives in one helper, `Slots`, at the API boundary.

  ```lua
  -- before
  for slot = 0, 40 do local item = player:getItem(slot) end
  -- after
  for slot = 1, 41 do local item = player:getItem(slot) end
  ```

### Added

- **`core:ref`**: local reactive values (`ref.new`, `get`, `set`, `update`, `watch`) plus auto-tracking `ref.effect` and
  `ref.computed`. See [ref](/libraries/ref).

  ```lua
  local ref = require "core:ref"
  local price, qty = ref.new(3), ref.new(2)
  local total = ref.computed(function() return price:get() * qty:get() end)
  total:watch(function(new) print("total", new) end)
  qty:set(5)   -- prints "total 15"
  ```
- **`core:ui3d`**: UI panels you can build in the world out of virtual displays. See [ui3d](/libraries/ui3d). It has:
  - Layout with `col`, `row` and `stack`, and the widgets `text`, `button`, `icon`, `bar` and `toggle`.
  - `ui.show` and `ui.each` for content that changes.
  - Styles with hover, press and disabled states. Any prop can be a plain value, a `Ref` or a function.
  - Hover by ray against the panel plane; clicks through one interaction display.
  - `hover` and `press` modes, per panel or per widget: `"viewer"` (default) shows the state only to the player
    causing it, `"shared"` shows it to everyone.
  - Button sounds: a click on press by default, with optional hover and disabled sounds, played to the player or at
    the widget depending on the mode.
  - Icons as text components: item sprite, sprite, font glyph, player head, or a name from `theme.icons`. They can
    sit inline in text, and `model = true` gives a 3D item.
  - Format strings: `ui.text("HP: %s", hp)`, where each argument is a value, a `Ref` or a function.
  - Per-player panels from a `function(player)` tree.

  ```lua
  local ref, ui = require "core:ref", require "core:ui3d"
  local score = ref.new(0)

  ui.panel { at = pos, facing = "north", width = 3 } {
    ui.col { gap = 0.05, pad = 0.1,
      ui.text("Score: %s", score),
      ui.button { "+1", onClick = function(player) score:update(function(n) return n + 1 end) end },
    },
  }
  ```
- **`entity.eyePos`** (read-only): the eye position of any entity, correct for its type and pose.

  ```lua
  local eye = player.eyePos              -- sneaking or swimming lowers it; a mob uses its own eye height
  local hit = player:raycast(20)
  ```
- **`player:saveData()`** writes a player's data to disk right away, if it changed since the last write. See
  [Storage](/reference/storage).

  ```lua
  player:saveData()
  ```
- **`mob.pathReaches`** tells a complete path from a partial one (one that only gets to the closest reachable point).
  **`entity.followRange`** reads and writes the `follow_range` attribute, which also caps how many nodes the path
  finder may visit.

  ```lua
  mob.followRange = 40
  if mob.pathReaches == false then print("target is walled off") end
  ```
- **`entity.drops`** (cancellable) is the loot step of a death. `e.drops` is the list of items vanilla would drop (loot
  plus a mob's equipment), and you can remove, replace or add entries; the final list is what spawns.
  - Cancel it to drop no items, equipment or XP.
  - Write `e.xp` to change the XP.
  - Use it to turn drops off or rewrite them for your own mobs or dimension, instead of changing the server-wide
    `mob_drops` gamerule.

  See [Events](/reference/events).

  ```lua
  mc.on("entity.drops", function(e)
      e.drops = {}                       -- no items
      e.xp = 0                           -- no XP
  end)
  ```
- **`entity:swing(hand?)`** plays the arm swing of a living entity or player (the player sees it too).

  ```lua
  zombie:swing()
  player:swing("off")
  ```
- **Virtual display entities.** `world:display(kind, pos, props)` (`item`, `block`, `text`, `interaction`) creates a
  display that exists only as packets. See [Display](/reference/display-api) and [core:display](/libraries/display).
  - Nothing is saved to chunks; a script reload or shutdown removes the display from every client.
  - Visibility is per player: `viewers = "auto" | "manual" | {players}`.
  - One flat `props` table is used for both spawn and `set`. Changes made during a tick go out as one entity-data
    packet per viewer.
  - `h:moveTo`, `h:attach` (a virtual passenger that rides an entity), `h:show`/`hide`, and `onClick`/`onAttack` on
    `interaction` hitboxes.
  - `mc.displays()` lists the live ones.
  - The new library `core:display` adds quaternion and matrix math, `item`/`block`/`text`/`quad` helpers,
    `animate`/`spin`/`flyTo`/`fade`/`life`, rigs (`group`), timelines (`timeline`/`play`) and a `bar` widget.

  ```lua
  local label = world:display("text", pos, { text = "Hello", billboard = "center" })
  label:set { text = "Hi again" }
  label:moveTo(pos + vec(0, 1, 0))
  label:remove()
  ```
- **`player.container_click`** (cancellable) fires for every click in any open menu (chests, crafters, anvils,
  crafting grids, the player's own inventory) before vanilla handles it, so a script can keep items out of containers.
  See [Events](/reference/events).

  ```lua
  -- keep items out of chests
  mc.on("player.container_click", function(e)
      if not e.inPlayer then e:cancel() end
  end)
  ```
- **Icons in dialog buttons.** A `core:dialog` button label, tooltip or title can now be a text component table, so it
  can carry a sprite: `{ text = "", extra = { dialog.sprite("minecraft:item/diamond"), " Buy" } }`.
  `dialog.sprite(sprite, atlas?)` builds the `{ type = "object", atlas, sprite }` component. The raw
  `player:showDialog` converts component tables in the same fields. See [core:dialog](/libraries/dialog).
- **`player.swap_hands`** (cancellable) fires when the player presses the swap-offhand key (F) in the world, before
  the hands are exchanged. `main` and `off` hold the items before the swap. See [Events](/reference/events).

  ```lua
  mc.on("player.swap_hands", function(e) e:cancel() end)
  ```

### Fixed

- **Virtual displays no longer leave frozen ghosts** on a client after the player respawns far away. Viewers are now
  tracked by UUID, a respawn or world change sends a remove, and `remove()` and `hide` reach every connected client
  that was sent the display.
- **Numbers no longer follow the server locale.** `string.format` (`%f`, `%e`, `%g`, `%a`, `%q`) and
  `string.upper`/`string.lower` used the JVM default locale, so a server with a Russian locale wrote `71,250649` and
  broke `@e[x=…]` selectors. They now always use `.` and `Locale.ROOT`. Servers on builds older than this one need the
  new jar.

## 0.19.0 — Script packages, plugins and ignis-voice (2026-11-13)

### Breaking

- **`require` namespaces are a closed set: `core:`, `pkg:`, `ext:`.** `require("ns:a.b")` used to fall back to the
  folder `<root>/ns/a/b.lua` for any other `ns`; it is now an error (`unknown namespace 'ns:'`). Use
  `require("ns.a.b")`. Module names also reject empty segments and `/`.

### Fixed

- Cancelling `player.use_item` resends the player's inventory, so an item the client predicted to use up (splash
  potion, snowball, egg, ender pearl) no longer looks gone until the next resync.

### Added

- **Script packages.** `config/ignis/packages/<folder>/ignis.json` (`id`, `version`, `entry`, `depends`, `optional`)
  turns a folder into a package: it loads before the loose scripts, dependencies first, and is reached with
  `require("pkg:id")` or `require("pkg:id.sub.module")`. Version ranges are semver predicates; a package that fails
  (missing dependency, version mismatch, cycle, error in its entry) is skipped together with everything that
  `depends` on it. Inside a package a plain `require("util")` resolves in the package folder only. See
  [Packages and plugins](/reference/packages).
  ```json
  { "id": "arena", "version": "1.0.0", "depends": { "ext:voice": "*" } }
  ```
  ```lua
  -- packages/arena/init.lua
  local menu = require("ui.menu")       -- packages/arena/ui/menu.lua
  -- any other script
  local arena = require("pkg:arena")    -- the entry of package 'arena'
  ```
- **Plugins.** Separate Fabric mods can add Lua modules backed by Kotlin: `require("ext:<id>")`. Without the plugin
  `require` fails with `plugin '<id>' is not installed`; packages declare `"ext:<id>": "<range>"` in `depends`. Plugin
  Lua stubs are copied to `config/ignis/.types/plugins/<id>/`. The Kotlin API (`IgnisPlugin`, `PluginEnv`,
  `LuaConvert`) is described in [Packages and plugins](/reference/packages#writing-a-plugin).
  ```lua
  local ok, voice = pcall(require, "ext:voice")  -- ok is false when the plugin is not installed
  ```
- **ignis-voice** plugin (`require("ext:voice")`): play `.ogg`/`.wav` files to players through Simple Voice Chat —
  emitters on entities, positions or player lists, volume categories, no resource pack.
  ```lua
  local voice = require("ext:voice")
  voice.category({ id = "music", name = "Music" })
  local theme = voice.load("music/theme.ogg")  -- relative to the script root or the calling package
  local h = voice.play(theme, { entity = player, category = "music", distance = 16 })
  -- h:stop() ends it early
  ```

- **Mob AI helpers.** `entity.onGround`; `world:isSolid(pos)`, `world:isPassable(pos)` (collision shape),
  `world:hasBlockTag(pos, tag)`; `world:breakBlock(pos, { drops, effects })` (break sound and particles, no
  `block.break` event); `world:setBreakProgress(pos, stage, sourceId?)` (crack overlay 0..9, `nil` clears).
- **Rich text in the action bar.** `player:sendActionBar` also takes a text component table (`text`, `color`, `font`,
  `shadow_color`, `bold`/`italic`/..., `extra`, and any other vanilla field), parsed by the game's component codec.
  See [player API](/reference/player-api#playersendactionbartext).
- **Data components on items.** `item:getComponent(id)`, `item:setComponent(id, value)`, `item:removeComponent(id)`
  (explicit removal) and `item:resetComponent(id)` (back to the item type's default) work for any component through its
  codec; `mc.createItem` takes `components = { ["minecraft:x"] = v }`. Shortcut properties `item_model`,
  `tooltip_style`, `rarity`, `item_name`, `glint`, `max_stack_size`, `use_cooldown` (`{seconds, group}`) and
  `custom_model` (`{floats, flags, strings, colors}`, `custom_model_data` stays the first float) are accepted by
  `mc.createItem` and `items.define` as well. See [ItemStack](/reference/itemstack-api#data-components).
- **Cooldowns.** `player:setCooldown(group, ticks)`, `player:getCooldown(group)` (remaining ticks) and
  `player:clearCooldown(group)`, where `group` is an item id or a `use_cooldown` group.
- **Custom data on items.** `item:getData(key)` and `item:setData(key, value)` (`nil` removes) read and write the
  stack's vanilla `custom_data` component; `mc.createItem` takes `data = { ... }`. Values are booleans, strings,
  numbers (integral numbers are stored as int/long, others as double), and nested tables (a sequence is a list, any
  other table a compound with string keys). They come back as equal Lua values. See [ItemStack](/reference/itemstack-api#custom-data).
- **`e.amount` is writable in `entity.hurt`.** The value is read back after dispatch and used as the damage, later
  handlers see it, and an amount of 0 or less drops the hit like a cancel. The event is now dispatched from a mixin on
  `LivingEntity.hurtServer` instead of Fabric's `ALLOW_DAMAGE`.

- **Dialogs (Minecraft 1.21.6+).** Raw API: `player:showDialog(spec)` (a registry dialog id, or a table in the vanilla
  dialog JSON shape; an `Item` is accepted where an item stack is expected), `player:closeDialog()` and
  `player:runCommand(cmd)` (runs with the player's own permissions, unlike `mc.execute`). New event
  `player.custom_click` (`player`, `id`, `payload`) for `custom` dialog actions. New library `core:dialog`
  (`dialog.show` with text/number/option/bool inputs, button, command, link and copy buttons, checked input values,
  `onClose`); see [dialog](/libraries/dialog).
- **Capturing and saving structures.** `world:captureStructure(pos1, pos2, { entities, ignore })` captures an area
  (up to 500 000 blocks, block entities kept, structure blocks in DATA mode included) as a structure, and
  `structure:save(path, { root })` writes it as a vanilla `.nbt` file into a script root (the first by default), readable by
  `mc.loadStructureFile`. See [structure API](/reference/structure-api).
- **Preload scripts and custom dimensions.** Files `*.preload.lua` at any depth of a script root run once at server
  start, before worlds exist, with only `preload`, `print`, the Lua standard library and `require`. `preload.dimension(id,
  options)` declares a dimension (void or flat generator, biome, `min_y`/`height`, sky: `time = "day"|"night"`, ambient light,
  skylight, ceiling); it is then available as `mc.world(id)` and a `teleport` target. `/ignis reload` does not re-run
  preload scripts, it warns that a restart is required. See [preload scripts](/reference/preload).
- **Multiple script roots.** `script_roots` in `config/pxignis.json` (default `["config/ignis"]`) lists the
  folders scripts load from: roots in the listed order, `.lua` files sorted by name inside a root, and `require` searches
  the same roots, so the first root wins for a duplicate module. Relative paths resolve against the server run dir,
  absolute ones are allowed, a missing root is skipped with a warning. `package.path` lists every root; the symlink
  check stays per root. See [configuration](/reference/configuration#script-roots).
- **Pause-menu button.** `config/pxignis.json` (`menu.enabled`, `menu.title`, `menu.button`; off by default) adds the
  dialog `pxignis:menu` to the pause screen and quick actions menu; a click is the `player.custom_click` event with id
  `pxignis:menu`.
- `mc.warn(context, text)` reports a script warning to the log and to operators; `mc.decodeDialog(spec)` checks a
  dialog table against the game's codec without showing it.

## 0.18.0 — Event model, MC 1.21.11 + 26.3, parallel workers, particles (2026-11-12)

### Breaking

- **Particles:** `world:particle(id, pos, opts)` is removed. Build a particle once with the global
  `particle(id, data?)` (type fields such as `color`, `block`, `item` go in `data`, so `count` is no longer both the
  particle count and the item stack size) and send it with `world:emit(particle, pos, opts?)` or
  `world:emitMany(particle, positions, opts?)`. `opts` are `count`, `spread`, `speed`, `velocity`, `alwaysShow`,
  `viewers`; any other key is an error. `spread` accepts a `Vec`, `{x,y,z}` or a number (a `Vec` used to be ignored),
  `velocity` spawns one particle moving along a vector, `viewers` limits who sees it. `particle` is not available in
  `async.parallel` workers. New library `core:particles` (`fx.play`, `fx.seq`/`par`/`loop`/..., `fx.circle`/`burst`/
  `helix`/...) builds tick-driven effects on top; see [particles](/libraries/particles).
- **Supported Minecraft versions are now 1.21.11 and 26.3.** Minecraft 1.21.10 is no longer built or published.
  One jar per version (`PxIgnis-<version>-fabric-1.21.11.jar`, `PxIgnis-<version>-fabric-26.3.jar`).
- **Unknown registry ids are errors.** `world:spawn`, `world:setBlock`, `world:setBlockState`, `world:fill`,
  `world:getEntities` (type filter), `player:give` and `mc.createItem` throw `<what> '<id>' не найден` instead of
  silently producing air or a pig.
- **`block.break`, `block.place`, `player.use_item` (formerly `player_block_break`, `player_block_place`,
  `player_use_item`) and `entity.type`** report namespaced ids
  (`minecraft:stone`); they used to report the numeric registry id.
- **Vectors:** assigning an unknown field (`v.w = 1`) throws. `{x, y, z}` arrays are accepted everywhere a vector is.
- **Sandbox:** `load` never loads bytecode (`mode` containing `b` is an error, the default is `"t"`), `string.dump` is
  removed. `mc.loadStructureFile` takes a path relative to `config/ignis` and rejects anything outside it.
  Modules and structure files reached through a symlink that leaves `config/ignis` are no longer found.
- **`world.raining` / `world.thundering`** read the level's weather flags. `thundering = true` also turns rain on,
  `raining = false` also turns thunder off.
- **Async:** Lua runs on the server thread only. `async.task(fn, ...)` and `async.run(fn, ...)` no longer take an
  executor; the `"threadpool"` executor and `async.mutex` are removed. `task:try()` is `task:wait(true)`;
  `async.allSettled(list)` is `async.all(list, { settled = true })`. A reload cancels pending tasks, waiters and
  `fetch` requests. `async.fetch` rejects a URL without scheme and a timeout <= 0.
- **GUI containers:** while `container:onClick` is set, every click in the menu (GUI slots, the player's own slots
  with `inGui = false`, clicks outside the window with `slot = nil`) goes through the callback and passes only if it
  returns `true`; `nil`/`false`/an error cancel it. The callback gets a sixth argument `inGui`. `LockableInventory` is
  gone (`mc.createInventory` returns a plain inventory); `inv:getItem`/`setItem` with a slot out of range and
  `inv:open` with a size that is not 9 × 1..6 raise errors. `chestgui` keys its containers by `player.uuid`, a button
  must return `true` to let a click through and shift-click from the player's inventory is cancelled.
- **Events:** `block.place` (`player_block_place`) reports the placement position and the placed block and fires inside
  the placement (once, cancellable), not on every right-click with a block item. `player.pickup`
  (`player_pickup_item`) fires once per pickup attempt, after the pickup delay; `player.consume`
  (`player_consume_item`) is for players only and a cancel resends the inventory.
- **`mc.broadcast(text, overlay)` / `world:broadcastInRange(text, pos, range, overlay)`:** `overlay` is a boolean
  (action bar); a number is an error and the title timings are not touched. `simple.defaultOverlay` is removed.
- `entity.pos = v` teleports (a player gets the position packet) instead of `setPos`; `player.gamemode = "typo"`,
  an unknown boss bar colour/style and an out-of-range `item.count` raise errors; boss bar players are removed on
  leave; the sidebar is keyed by UUID; block state properties take strictly typed values (`boolean` for flags, an
  integer within range for numbers).
- **Regions:** a region covers at most 1024 chunks (`world:createRegion`/`region:setBounds` raise an error beyond
  that); a destroyed region's methods raise errors. The client wireframe debugging (`/ignis debug regions`, the five
  `Region*Payload` packets, the client entrypoint) is removed until real rendering exists. `enter` / `leave`
  (`entity_enter` / `entity_leave`) follow region membership, so a teleport across dimensions produces one of each;
  chunks are computed with `floor`, so negative coordinates land in the right chunk; the region `death` event
  (`entity_death` / `player_death`) now actually fires (it was never called).
- **Commands:** `choice=a,b` registers one Brigadier literal per option (vanilla parsing, errors and completion;
  non-ASCII options work); an option with a space, an empty or a duplicate option is an error at `register`.
  The `target` argument type is removed (use `player`). `int` arguments arrive as integers, `block_pos` as a `Vector`.
  Repeating an argument name in one syntax string is an error at `register`.
- **Persistent data** (`mc.data`, `player.data`) are plain Lua tables; invalid values (functions, userdata, cycles,
  `NaN`, keys that are not strings or integers) fail when the table is **saved**, with a path such as
  `data.shop.items[3]: function`, not at assignment. A table with keys exactly `1..n` is a JSON list, any other
  table an object. A corrupt file is renamed to `<name>.corrupt-<time>`. Data is also saved every 5 minutes.
- **`world.players`** returns a fresh wrapper table for each player on every access (the per-world cache is gone).
- **`nova.sync` is removed.** Use `async.parallel` for heavy calculations.
- **The `\{ … }` lambda syntax and the `--# nova syntax` pragma are removed.** Write `function(...) ... end`.
- **Reading an undefined global is an error** (`global 'x' is not defined`). Test for an optional global with
  `rawget(_G, "x")`.
- **The `vec` metatable is frozen**, so workers can share it: `getmetatable(v).name = ...` raises
  `attempt to modify a frozen table`.
- **Wrappers are strict.** Assigning an unknown field, a read-only field or a method on any wrapper (entity, player,
  world, item stack, inventory, container, boss bar, sidebar, hologram, region, structure) raises an error instead
  of silently storing the value. Keep per-object state in your own table.
- **`mob:setAI` keeps the mob's Brain.** It no longer wipes it (`removeAllBehaviors` was not undone by `clearAI`, so
  villagers and piglins stayed without behaviour for good): brain-driven mobs get the Lua goal next to their own
  behaviour, so vanilla behaviour keeps running while the goal runs. A goal pausing (`Goal.stop()`) no longer ends
  the Lua AI; a Lua AI error is logged with the behaviour id.
- **New event model.** Built-in events have new names (`player.join`, `block.break`, `entity.hurt`, ...) and pass
  one event table `e` instead of positional arguments; cancel with `e:cancel(reason?)` instead of `return false`.
  **The old names are removed**, with no compatibility layer: rename every handler using the table under
  [Event names before 0.18](#event-names-before-018) and read its arguments from `e`.
- **Unknown event names are errors.** `mc.on`, `region:on` and `mc.emit` raise an error for a name that is neither
  a built-in event nor a namespaced custom event `prefix:name` (both parts non-empty), e.g.
  `unknown event 'player.jion'. Did you mean 'player.join'?` or
  `unknown event 'boss_killed'. Custom events must be namespaced, e.g. 'mymod:boss_killed'`. Such a handler used to
  be registered and never called. Rename custom events without a prefix (`boss_killed` → `mymod:boss_killed`).
- **Cancelled events skip later handlers** unless they are registered with `{ receiveCancelled = true }`.
- **Errors cancel.** A handler of a cancellable event that throws now cancels the event (a crashing whitelist used to
  let everyone in).
- **`mc.emit` refuses built-in event names.** It returns `false` when a handler of the custom event returned `false`.
- **Region events** are `enter`, `leave`, `move`, `death`, `tick` and `destroy`, with `e.entity` / `e.player` /
  `e.region`. The old `entity_*` / `player_*` names are removed; a player-only handler checks `e.player`.

#### Event names before 0.18

`mc.on`:

| Removed (positional arguments)                          | Use                 |
|---------------------------------------------------------|---------------------|
| `player_join_init(player)`                              | `player.login`      |
| `player_join(player)`                                   | `player.join`       |
| `player_leave(player)`                                  | `player.leave`      |
| `player_respawn(player, alive)`                         | `player.respawn`    |
| `player_chat(player, message)`                          | `player.chat`       |
| `player_move(player, from, to)`                         | `player.move`       |
| `player_use_item(player, hand, item, itemId)`           | `player.use_item`   |
| `player_attack_entity(player, entity)`                  | `player.attack`     |
| `player_interact_entity(player, entity, hand)`          | `player.interact`   |
| `player_kill(player, target, damageSource)`             | `player.kill`       |
| `player_consume_item(player, item)`                     | `player.consume`    |
| `player_pickup_item(player, item, count)`               | `player.pickup`     |
| `player_drop_item(player, item, count)`                 | `player.drop`       |
| `player_block_break(player, pos, blockId)`              | `block.break`       |
| `player_block_place(player, pos, blockId)`              | `block.place`       |
| `entity_spawn(entity)`                                  | `entity.spawn`      |
| `entity_despawn(entity)`                                | `entity.despawn`    |
| `player_hurt(player, damageType, amount)`               | `entity.hurt` with `e.player` |
| `entity_hurt(entity, damageType, amount, source)`       | `entity.hurt`       |
| `player_damage(player, damageType, amount, blocked)`    | `entity.damaged` with `e.player` |
| `entity_damage(entity, damageType, amount, source, blocked)` | `entity.damaged` |
| `player_death(entity, damageType, amount)`              | `entity.death` with `e.player` |
| `entity_death(entity, damageType, amount)`              | `entity.death`      |

`region:on`:

| Removed (positional arguments)                          | Use                     |
|---------------------------------------------------------|-------------------------|
| `entity_enter(entity)`                                  | `enter`                 |
| `player_enter(entity)`                                  | `enter` with `e.player` |
| `entity_leave(entity)`                                  | `leave`                 |
| `player_leave(entity)`                                  | `leave` with `e.player` |
| `entity_move(entity, from, to)`                         | `move`                  |
| `player_move(entity, from, to)`                         | `move` with `e.player`  |
| `entity_death(entity, damageType, amount)`              | `death`                 |
| `player_death(entity, damageType)`                      | `death` with `e.player` |

The fields of each event are listed in [Events](/reference/events#event-reference) and
[Region API](/reference/region-api#events).

### New

- **`region:emit(name, ...)`** fires a custom event on one region and returns `false` if a handler cancelled it by
  returning `false`. The name is namespaced (`prefix:name`); only that region's `region:on` handlers run, with the
  arguments as passed. See [Region API](/reference/region-api#regionemitevent).
- **`entity.yaw`, `entity.pitch`, `entity.noGravity`, `entity.velocity`, `mob.noAi` and `entity:remove()`** (`remove`
  was documented in the type stubs but did not exist). `remove()` discards the entity without death or loot and
  refuses players.
- **`async.parallel(fn)`** runs a Lua function on a pool thread in an isolated state and waits for the result.
  Captures and arguments are copied on every call; `table.freeze(t)` tables, `vec` and the shared objects
  `async.map()`, `async.counter()` and `async.channel()` cross by reference or copy as described in the Async API.
  `/ignis reload` cancels running and queued calls.
- **`table.freeze(t)` / `table.isfrozen(t)`**: deep, permanent read-only tables.
- **Handler options** for `mc.on` and `region:on`: `priority` (a number, higher runs first; aliases `lowest` ...
  `highest`), `receiveCancelled`, `throttle`.
- **Script errors in chat**: errors in handlers, commands, scheduled tasks, mob AI behaviours and async callbacks are
  sent to players with `px.ignis.prompt_errors` (operators by default), at most once per 10 seconds per error.
- **Editor support**: `config/ignis/.types/` (LuaLS type definitions, refreshed on start) and `.luarc.json` (created
  once). Event handlers are typed per event.
- **`/ignis watch on|off`**: reload automatically when a `.lua` file is saved (`-Dpxignis.watch=true` to start on).
- **`/ignis eval <lua>`**: run Lua in the scripts' environment, `me` is the caller (`px.ignis.eval`).
- **`/ignis status`**: loaded scripts, handlers per event, commands, scheduled tasks, regions.
- `player.login` kick message: `e:cancel("reason")`.

### Bugfixes

- `Vector`: all vectors compared equal to each other and field access threw `Vector expected, got userdata`
  (`LuaUserdata(this)` was compiled to a reference to the companion object).
- The string metatable belonged to the first Lua state that loaded the string library, so `s:method()` kept using
  that state's `string` table after a script reload. Every state now has its own.
- `Vector.ZERO` was a shared mutable singleton; writing to a "zero" vector changed every other one.
- A script error at server start no longer leaves the server without a runtime: `/ignis reload` keeps working and
  event handlers of the mod and its mixins behave like vanilla until a runtime exists.
- `EventBus`: adding or removing handlers from inside a handler no longer skips or double-calls neighbours; a handler
  removed by a neighbour is not called later in the same dispatch.
- Coroutine resume wrote one register too many (`FIXME cc - 1`), which could throw `ArrayIndexOutOfBoundsException`
  when the resumed call sat at the top of the frame.
- Yielding from a Lua callback inside a Java library function (`string.gsub`, `table.sort`) or inside a Lua closure
  called through `pcall` / `xpcall` / a metamethod used to continue the Java function and return a corrupted
  result. It now raises `attempt to yield across a C-call boundary` (`pcall(coroutine.yield, ...)` and
  `pcall(continuableFn)` still suspend).
- Persistent data: a numeric-looking string no longer turns into a number, `2^40` and `{[1001] = 1}` survive a
  reload, and a corrupt data file is renamed instead of silently emptied and overwritten.
- `init` fired twice at server start (once from the script load, once more after `server_start`).
- `block.place` (`player_block_place`) fires, and can be cancelled, for every block item. It was hooked inside
  `BlockItem.placeBlock`: beds override that method without calling `super` (no event at all), and doors and other
  tall blocks set their upper half first, so a cancel left it standing.
- `world:spawnHologram` with an invalid option (`{ billboard = "typo" }`) raised the error but left a registered
  hologram behind.
- Async callbacks (`fetch` results, parallel results, task starts, coroutine resumes, channel wake-ups) never run
  inline any more: they are queued and run from the server tick, so a callback cannot re-enter the code that
  registered it (`promise:resolve()` returns before the waiting coroutine continues). A chain of wake-ups is still
  worked off within the same tick. A channel `receive` that was woken while registering no longer resumes its
  coroutine twice. `async.run`, `task:wait`, `async.all`, a blocking channel `send` / `receive` and calls of
  `async.parallel` functions outside a coroutine raise an error before starting any work. A parallel function
  that raises a non-string error object reports it as a string.
- `throttle` on region handlers only counted down while the region had a `tick` handler; the global bus only while
  some `tick` handler existed.

### Internal


- Multi-version build: `-PtargetVersion=1.21.11|26.3` selects `gradle/versions/<v>.properties`. 1.21.11 is built with
  Loom remapping, 26.3 uses the unobfuscated Loom flavour (no mappings, Java 25).
- All sources now use Mojang mappings (previously Yarn). Version-specific code lives in `src/version-<v>/`
  (`Compat`, per-version mixins and access widener).
- Gradle 9.8, Fabric Loom 1.19, Kotlin Gradle plugin 2.3.21.
- `ContainerManager` is no longer a singleton: `IgnisRuntime` owns it and GUI inventories hold a reference to it.
  `EntityWrap.sharedPlayerCache` / `sharedTickProvider` and `PlayerListWrapper` are gone; see the `world.players` note.
- Build: Loom pinned to release 1.19.4 (was `1.19-SNAPSHOT`), the Kotlin and fabric-language-kotlin versions live in `gradle.properties` / `gradle/versions/*.properties` once, `mavenLocal()` and the unused maven publication are gone, the `fabric.mod.json` Kotlin dependency requires 1.13.8+kotlin.2.3.0, CI uploads only the two versioned jars. `ServerPlayNetworkHandlerMixin` is shared (`Compat.isThrowClick` / `isOutsideClick`); `Compat.fastCos/fastSin/isAdmin` are replaced by `Mth` / `ServerPlayer.isAdmin()`.

## 0.17.1 — CI and bootstrap fixes (2026-08-01)

### Bugfixes

- **Bootstrap crash on 1.21.10/1.21.11**: PxIgnis no longer shadows its own copy of `commons-lang3` (pulled in
  transitively by BCEL for LuaJC bytecode generation). The embedded 3.14.0 lacked the `Mutable.get()` method that
  Minecraft 1.21.11's `Spline` codec expects, throwing `NoSuchMethodError` during registry bootstrap. The mod now uses
  Minecraft's bundled `commons-lang3` instead (3.17.0 on 1.21.10, 3.19.0 on 1.21.11).
- **Modrinth release publishing**: Updated the publishing action to Node 24 and disabled optional version unfeaturing,
  avoiding a post-upload authentication failure while preserving artifact uploads.

## 0.17.0 — Async coroutines, region debug overlay (2026-08-01)

### Breaking

- **`mc.task`, `mc.run`, `mc.prun`, `mc.sleep`, `mc.fetch`** removed from the `mc` table. Use `require "async"` instead.
- **`async.task` / `async.run` now require an explicit executor** — `"main"` or `"threadpool"`.

### New API

#### `require "async"` — coroutine-based async module

Load with `local async = require "async"`. Every task picks where its Lua code runs:

| Executor       | Intended use                                                       |
|----------------|---------------------------------------------------------------------|
| `"main"`       | Minecraft server thread — safe for players, worlds, entities, etc. |
| `"threadpool"` | Bounded worker pool — expensive pure-Lua computation only          |

`"main"` runs on the server thread and must stay short. `"threadpool"` runs off-thread and must not touch Minecraft
objects or shared globals. I/O (`async.sleep`, `async.fetch`) is already non-blocking and needs no thread pool.

| API                                 | Description                                                                          |
|-------------------------------------|--------------------------------------------------------------------------------------|
| `async.task(executor, fn, ...)`     | Runs `fn(...)` on an executor; returns a task (awaitable)                            |
| `async.run(executor, fn, ...)`      | Runs `fn(...)` and waits; returns raw values, throws on error                        |
| `async.promise()`                   | Creates a manually-settleable promise                                                |
| `task:wait()`                       | Yields until done; returns the raw result values, throws `LuaError` on task error    |
| `task:try()`                        | Yields until done; returns `true, result...` or `false, error` (pcall-like)          |
| `task.done`                         | `true` once the task/promise has settled                                             |
| `task.state`                        | `"pending"`, `"resolved"`, or `"rejected"`                                           |
| `promise:resolve(...)`              | Settles the promise with a value; returns `true` if it was the first settlement      |
| `promise:error(msg)`                | Rejects the promise; returns `true` if it was the first settlement                   |
| `async.all(t1, t2, ...)`            | Waits for all tasks; throws the first error after all settle                         |
| `async.allSettled(t1, ...)`         | Waits for all tasks; never throws; returns `{ ok, value/error }` per input           |
| `async.sleep(ticks)`                | Yields the coroutine for N ticks (20 = 1s)                                           |
| `async.fetch(url)`                  | HTTP request, yields the coroutine; returns response table                           |
| `async.fetch {...}`                 | Full request with `{ url, method, headers, body, json, timeout }` options            |
| `async.mutex()`                     | Coroutine-safe mutex; `mutex:with(fn, ...)` runs with exclusive ownership            |

Tasks run as proper Lua coroutines — they can call `async.sleep`, `async.fetch`, and `task:wait()` internally.

```lua
local async = require "async"

-- Parallel computation on the worker pool
local left = async.task("threadpool", function() return generate_chunk(1) end)
local right = async.task("threadpool", function() return generate_chunk(2) end)
local results = async.all(left, right)

-- Back on the server thread
async.run("main", function()
    apply_chunk(results[1].value)
    apply_chunk(results[2].value)
end)

-- Waiting for I/O is already non-blocking
local response = async.fetch("https://api.example.com/data")
print(response.ok and response.text or response.error)

-- Error handling
local ok, err = async.task("threadpool", function() error("boom") end):try()
if not ok then print("failed:", err) end

-- Promises
local p = async.promise()
mc.schedule(20, function() p:resolve("done") end)
print(p:wait())

-- Mutex
local mutex = async.mutex()
mutex:with(function() return update_shared_cache() end)
```

#### Region debug overlay

- **Server-side region sync**: opted-in players receive the regions in their 4-chunk interest radius as incremental
  diffs (`/ignis debug regions`, ops only). Bounds changes re-sync as upserts; a one-time warning fires at the
  256-region cap.
- **Client-side registry** (`src/client`): thread-safe region box store toggled by the command. Wireframe rendering
  stays a documented no-op until the renderer API is available in the mod's Fabric/Yarn set.

### Internal

- **Async suspend bridge**: `luaSuspendFunction` / `luaSuspendFunctionNil` let Lua coroutines call Kotlin `suspend`
  blocks without blocking the server thread. The coroutine yields, the block runs on a `CoroutineScope`, and the result
  resumes the coroutine via a per-thread `LuaThread.ResumeHandler` — set on the main thread and inherited by child
  coroutines, dispatching resumes back to the server. Calls from outside a coroutine or without a resume handler raise
  a clear `LuaError` instead of hanging. See `docs/async-suspend-bridge.md`.
- **`lua_resume_sync`**: now sets and restores `LuaState.current()` so thread-local state lookups work on the server
  thread like they do in async coroutines.
- **EventBus**: Lua closure handlers now run through a `LuaThread` instead of being invoked directly, so `async.sleep`,
  `async.fetch`, and suspend functions work inside event callbacks like they do in scheduled tasks and commands.
- **Executor registry + thread pool**: `AsyncExecutorRegistry` with bounded `PxIgnis-async-*` worker pools, shut down
  on server stop. `LuaThread.executionContext` propagates the owning executor to child coroutines.
- **Serialized resumption**: a per-coroutine resume gate guarantees one `thread.resume()` at a time, so asynchronous
  completions never interleave with a coroutine that is already running.
- **Scheduler**: now thread-safe (lock-protected queue, volatile tick counter) for cross-thread task scheduling.
- **modScope**: `IgnisRuntime` owns a mod-lifetime `CoroutineScope` (`SupervisorJob`, cancelled on server stop).
  `LuaMcApi.suspendFunction` wraps it for convenience. `RegionManager` gained a shared state provider so region events
  resolve the Lua state like the root event bus does.
- **Build**: split client source set (`loom.splitEnvironmentSourceSets`); each region payload now has a unique
  `CustomPayload.Id` (they previously shared one identifier and collided at registration).

## 0.16.1 — Interop refactor, scheduler bounds, template fixes (2026-06-26)

### Bugfixes

- **Scheduler**: Added `MAX_TASKS_PER_TICK = 1024` cap to prevent server hang from runaway scheduled tasks.
  `clear()` now also resets the task ID counter.
- **StorageManager**: `globalData` is no more nullable.
- **Reload error handling**: Wrapped `reloadResources` mixin in try/catch so a script crash on resource reload
  doesn't break the server.
- **items.lua**: Template now preserves all custom keys from `opts` instead of a whitelist. `items.find` now
  accepts a string (template name) in addition to item tables.

### Internal

- **Lua interop refactor**: Replaced anonymous `object : VarArgFunction() { ... }` with typed bridge classes
  helper functions (`luaFunction`, `luaFunctionNil`,
  `luaVarFunction`). Added Kotlin<->Lua value conversion helpers: `.toLua()`, `.takeIfValid()`, `.asLuaString()`,
  `.asJString()`, `.asTable()`, `.asFunction()`, `.asObject()`, `.orNil()`.
- **EntityWrap**: Moved shared player cache and tick provider into companion properties, removing per-instance
  coupling. All wrappers pass shared state through `WorldWrap.wrap(world, playerCache, tickProvider)`.
- **Vector.toVec3d / toBlockPos**: Moved from root `Utils.kt` into `Vector.Companion`.
- **AsyncLib**: Added URL validation in `mc.fetch`; replaced anonymous functions with bridge helpers.
- **ScriptEnvironment / MetaTableBuilder / LuaMcApi / Utils.kt**: Import cleanup and bridge type migration.
- **Docs**: Added Russian translation for the documentation site.

## 0.16.0 — Items library, player_death rework, world expansion, boss bar

### Breaking

- **`world:particle`**: the `data` field has been removed from the `opts` table. Particle-specific NBT fields (`color`,
  `block`,
  `scale`, `power`, etc.) now live directly in the same `opts` table alongside `count`, `spread`, and `speed`. Replace
  `{ data = { color = {1,0,0}, scale = 1 } }` -> `{ color = {1,0,0}, scale = 1 }`.
- **`player_death`**: now cancellable and merged with `entity_death` handling. Signature changed
  from `(player, damageType)` to `(entity, damageType, amount)`. Fires from `ALLOW_DEATH` instead of
  `AFTER_DEATH`.
- **`world:broadcastInRange`**: arguments changed from `(text, x, y, z, range)` to `(text, pos, range)`

### New API

#### `mc.*` — commands & boss bar

| API                                       | Description                                                                                                |
|-------------------------------------------|------------------------------------------------------------------------------------------------------------|
| `mc.execute(cmd, opts?)`                  | Executes a command with `{as=entity, at=pos}` options                                                      |
| `mc.createBossBar(title, color?, style?)` | Creates a boss bar with `addPlayer`, `removePlayer`, `destroy` methods and `progress`/`visible` properties |
| `mc.getMetatable("bossbar")`              | Returns the boss bar shared metatable                                                                      |

- [mc API](https://ignis.pyxiion.ru/reference/mc-api) · [Bossbar API](https://ignis.pyxiion.ru/reference/bossbar-api)

#### `world:*` — block state, biome, explosions

| API                                            | Description                                                                         |
|------------------------------------------------|-------------------------------------------------------------------------------------|
| `world:getBlockState(pos)`                     | Returns `{ id, properties }` table with typed property values                       |
| `world:setBlockState(pos, { id, properties })` | Sets block with property overrides                                                  |
| `world:getBiome(pos)`                          | Returns biome ID string                                                             |
| `world:getBorder()`                            | `.center`, `.size`, `.damage`, `.warningTime`, `.warningBlocks`, `.damageThreshold` |
| `world:explode(pos, power, opts?)`             | Creates explosion with `{fire, destruction}` options                                |
| `world:strike(pos, opts?)`                     | Spawns lightning bolt with `{effect}` option                                        |
| `world:getEntitiesBySelector(selector, opts?)` | Entity selector queries — `@a`, `@e`, `@e[type=...,distance=..N]`                   |

- [World API](https://ignis.pyxiion.ru/reference/world-api)

#### `player:*` — title

| API                                                          | Description           |
|--------------------------------------------------------------|-----------------------|
| `player:sendTitle({title, subtitle, fadeIn, stay, fadeOut})` | Table-based title API |

- [Player API](https://ignis.pyxiion.ru/reference/player-api)

#### `core:items` library

Define custom item templates with scripted callbacks. Templates bundle a base item ID with
`custom_model_data`, display properties, and optional callback functions:

```lua
local items = require "core:items"

local wand = items.define {
    id = "stick", modelData = 1001,
    name = "&5Magic Wand",
    onUse = function(p, h, item, tpl) p:sendMessage("Poof!") end,
    onTick = function(p, item, hand, tpl) p:sendActionBar("Wand ready") end,
}
```

| Function                      | Description                                                                               |
|-------------------------------|-------------------------------------------------------------------------------------------|
| `items.define(opts)`          | Creates an item template; returns template with `:make()`, `:matches()`, `:has()` methods |
| `items.is(item, template)`    | True if item matches by `id` + `modelData`                                                |
| `items.find(item)`            | Returns matching template or nil                                                          |
| `items.has(player, template)` | True if player has a matching item in inventory                                           |

Callbacks: `onUse`, `onAttack`, `onConsume`, `onPickup`, `onInteractEntity` (cancellable),
`onTick` (held), `onInventoryTick` (any slot).
See [items library](/libraries/items).

### New Events

| Event                 | Cancellable | Args                           | Description                                           |
|-----------------------|-------------|--------------------------------|-------------------------------------------------------|
| `player_consume_item` | ✅           | `player`, `item`               | Fires when a living entity finishes consuming an item |
| `player_pickup_item`  | ✅           | `player`, `itemStack`, `count` | Intercepts item pickup from the ground                |
| `player_drop_item`    | ✅           | `player`, `itemStack`, `count` | Intercepts Q-drop / inventory click-throw             |
| `player_move`         | ❌           | `player`, `from`, `to`         | Fires on every position change                        |

### Bugfixes

- **`mc.players`**: Fixed stale wrapper after player death/respawn. The player wrapper cache was keyed by UUID and was
  never invalidated on respawn, causing `mc.players` to return a wrapper pointing at the removed
  `ServerPlayerEntity`.
- **`player_pickup_item`**: Fixed injection point, now it fires at the correct `getStack()` call instead of `remove()`.
  Renamed mixin from `PlayerEntityPickupMixin` to `ItemEntityPickup`. Properly cancellable.
- **Vector metatable**: Fixed `__index` so vector arithmetic and methods resolve correctly. (xD)
- **Lambda syntax**: Implicit return was removed — `\{ x -> expr }` must now be `\{ x -> return expr }`. This fixes
  code generation issues. And just because LuaJ doens't have a proper compiler with AST

### Internal

- **`core:items`** — 184-line Lua builtin registration library with `onTick`/`onInventoryTick` per-tick
  dispatch. Registers shared event listeners on `require`.
- **`player_death`** — moved from `AFTER_DEATH` to `ALLOW_DEATH`, merged with `entity_death` for
  cancellability.
- **`world:particle`**: now uses a custom builder for all particle types. Modded particles no more supported until
  Lua2Nbt parser appears.
- **WorldWrap**: `getBlockState`, `setBlockState`, `getBiome`, `getBorder`, `explode`, `strike`,
  `getEntitiesBySelector`.
- **EntityWrap**: `readNbt`/`writeNbt` removed.
- **PlayerWrap.sendTitle**: Table argument support.
- **BossBarManager**, **BlockStateCodec**, **LuaPackage**, **PlayerMoveDispatcher**.
- **PxLuaNova**: Integer fast-paths (`add`/`sub`/`mod`), `LuaThread.lastError` clearing, sealed number hierarchy.
- **MetaTableRegistry**: Backing-field refactor.
- **Utils.kt**: `asSequence()`/`toLuaTable()` helpers; removed `nbtToLua`/`luaToNbt`.
- **Coroutine error logging**: `resumeOrLog` now uses `LuaThread.lastError` for full stack traces instead of only the
  error message.

## 0.14.1 — MetaTableBuilder inheritance rework, EntityFactory, wrapper cleanup (2026-06-22)

Just bug fixes & refactoring.

### Internal

- **MetaTableBuilder**: `inherit()` now takes a lazy `() -> LuaTable` instead of
  `BuiltMeta` so it updates dynamically (basically fixed metatables bug).
- **EntityFactory**: New centralized `EntityFactory.wrap(entity)` that detects the type & uses the best wrapper
- **PlayerListWrapper**: Filters out removed players from the cached list (bugfix)
- **MetaTableBuilder test suite**: Full coverage for inheritance, method
  fallthrough, lazy caching, setters, pairs merging, and multi-level chains.
- `Iterator<LuaValue>.toLuaArray` helper (refactor).

## 0.14.0 — Entity pos simplification, new argument types, bugfixes (2026-06-21)

### Breaking changes

- **`entity.pos` is now a plain vector** — `entity.pos.x = 5` no longer works. Use `entity.pos = newPos`

### New API

| API                      | Description                         |
|--------------------------|-------------------------------------|
| `vec:length()`           | Returns sqrt(x²+y²+z²)              |
| `<name:entity>` arg type | Brigadier entity selector → wrapper |

### Bugfixes

- **`vec(x, y, z)` validation inverted** — the `require(args.narg() == 3)` check was
  incorrectly `!= 3`, causing valid 3-arg calls to throw.
- **Raycast** — fixed crash

### Internal

- `Scheduler` — `LuaClosure` paths use `resumeOrLog` with full stack traces; plain
  `LuaFunction` callbacks avoid coroutine overhead.
- `AsyncLib` (`mc.sleep`, `mc.fetch`) — uses `resumeOrLog` helper to log coroutine
  errors instead of silently failing.
- `CommandRegistrar` — command execution errors now include full stack traces.
- `MetaTableBuilder.__index` — uses `mt.get(key)` instead of `mt.rawget(key)` so
  that `__index` on the metatable itself is properly followed.
- `EntityWrap.pos` — simplified from lazy-cached proxy metatable to direct
  `Vec3d` read/write (removed `livePosTable`).
- `OperationHelper.checkNumber` — fixed operators bug where all `table + table` turned into 0.
- PxLuaNova regression test for `__add` on tables.

---

## 0.12.0 & 0.13.0 — Sync compiler, sandboxed require, item builder (2026-06-21)

### New API

#### `nova.sync()` — JIT compile to JVM bytecode

`nova.sync(fn)` JIT-compiles a Lua function for better performance. The compiled
function is cached and reused.

```lua
local add = nova.sync(\{ a, b -> a + b })
```

#### Sandboxed `require` - `core:` namespace

`require` now only loads modules from `config/ignis/`. Built-in libraries use a
`core:` prefix:

| Module    | Old                  | New (`core:` prefix)      |
|-----------|----------------------|---------------------------|
| Format    | `require "format"`   | `require "core:format"`   |
| Simple    | `require "simple"`   | `require "core:simple"`   |
| Chest GUI | `require "chestgui"` | `require "core:chestgui"` |

Prefixes may become available later for user scripts.

#### `mc.createItem` — table-based signatures

`mc.createItem` now accepts a component table in addition to the positional form:

```lua
mc.createItem("minecraft:diamond_sword", {
  name   = "§bBlade",
  lore   = { "A legendary sword" },
  count  = 1,
  unbreakable = true,
  custom_model_data = 42,
})

-- Single-table form:
mc.createItem { id = "minecraft:stone", count = 64 }
```

#### ItemStack JSON codec

New `mc.serialise` and `mc.deserialise` for ItemStacks:

```lua
local json = mc.serialise("item", item)    -- ItemStack → JSON string
local item = mc.deserialise("item", json)   -- JSON string → ItemStack
```

#### Lambda literal syntax (`\{ ... }`)

PxLuaNova's lambda literal syntax is available in PxIgnis scripts. Opt in per file
with `--# nova syntax` on line&nbsp;1. See [Language extensions](/reference/language)
for all four forms: named-arg (`->`), zero-arg expression, zero-arg chunk, and
trailing-block sugar.

### Breaking changes

| Change                                                                                        | Migration                                               |
|-----------------------------------------------------------------------------------------------|---------------------------------------------------------|
| `require "format"` / `"simple"` / `"chestgui"` now require `core:` prefix                     | `require "core:format"`                                 |
| Built-in Lua libs `io`, `os`, `debug` not loaded                                              | Rely on `math`, `string`, `table`, `bit32`, `coroutine` |
| `collectgarbage`, `loadfile`, `dofile` removed from globals                                   | Use `nova.sync()` or `require` for loading code         |
| `world:playSound(id, x, y, z, volume?, pitch?)` → `world:playSound(id, pos, volume?, pitch?)` | Pass `vec(x, y, z)` as second argument                  |

### Internal

- `LuaCmdLoader.kt` split into `IgnisRuntime`, `ScriptEnvironment`, `ScriptLoader`
- New `MetaTableBuilder` DSL for cleaner metatable construction (used by all wrappers)
- `Vfs` + `LuaRequire` — sandboxed module loading replacing `PackageLib`
- Package reorganisation: `commands/`, `api/wrapper/`, `api/manager/`, `api/util/` subpackages
- `ItemBuilder`, `ItemStackCodec` — new utility classes
- Test suite cleanup: removed `/ignis reload`-dependent tests (`HologramManagerTest`, `RegionTest`)
- Built-in Lua libraries (`demo.lua`, `format.lua`, `simple.lua`, `chestgui.lua`) updated
- All reference docs updated; new guide page *Events & Storage*

---

## 0.11.0 — Region API (2026-06-15)

### New API — [Region](/reference/region-api)

Spatial areas in a world with event subscriptions. Create with two corners (auto-normalized), subscribe to
enter/leave/move/death/tick events with optional per-callback throttling.

| API                              | Description                                                          |
|----------------------------------|----------------------------------------------------------------------|
| `world:createRegion(posA, posB)` | Creates a region between two corners                                 |
| `r:getBounds()`                  | Returns `{A, B}` — the two bounding corners (A = min, B = max)       |
| `r:setBounds(posA, posB)`        | Updates region bounds; re-evaluates entity membership                |
| `r:on(event, fn, opts?)`         | Subscribes to a region event; returns handler ID                     |
| `r:off(id)`                      | Unsubscribes a handler by ID; returns `true` if removed              |
| `r:contains(pos)`                | `true` if position is inside the bounds                              |
| `r:destroy()`                    | Destroys region, fires `destroy` event, clears handlers              |
| `r.players`                      | Sequence of players currently inside                                 |
| `r.entities`                     | Sequence of entities currently inside                                |
| `r.id`                           | Session-unique integer ID                                            |
| `r.world`                        | World the region belongs to                                          |
| `world.regions`                  | Sequence of all live regions in this world                           |
| `mc.getRegion(id)`               | Looks up a region by ID across all worlds; returns `Region` or `nil` |
| `world:getRegion(id)`            | Looks up a region by ID in this world; returns `Region` or `nil`     |
| `world:getRegionsAt(pos)`        | Returns a sequence of regions in this world containing `pos`         |

**Events**: `entity_enter`, `entity_leave`, `entity_move`, `player_enter`, `player_leave`, `player_move`,
`entity_death`, `player_death`, `tick`, `destroy`.

```lua
local r = world:createRegion({x=0,y=0,z=0}, {x=100,y=64,z=100})
r:on("entity_enter", function(e) e:sendMessage("Welcome!") end)
r:on("entity_move", function(e, from, to) print((to - from):length()) end, { throttle = 5 })
r:on("tick", function() end) -- auto-subscribes, no enableTick needed

-- Look up a region later by ID (e.g. one stored in mc.data)
local saved = mc.getRegion(r.id)
-- Find all regions at a position
for _, reg in ipairs(world:getRegionsAt({ x = 50, y = 64, z = 50 })) do
  print("In region", reg.id)
end
```

### [Updated Event System](/reference/events)

The event system was refactored into a single `EventBus` class backing both `mc.on` and `region:on`. Changes:

- **`mc.on` now returns a handler ID** (integer). Pass it to `mc.off(id)` to unsubscribe.
- **`mc.off(id)`** — new global API. Returns `true` if the handler was removed.
- **`region:on` now returns a handler ID**. Pass it to `region:off(id)` to unsubscribe.
- **`mc.on("tick", fn)`** — now works globally, same auto-subscribe semantics as regions. Fires every server tick.
- **`mc.emit` / `mc.on`** signatures unchanged.

```lua
local id = mc.on("player_join", function(p) print(p.name) end)
mc.off(id)  -- remove handler

local rid = r:on("entity_enter", function(e) e:sendMessage("Hi!") end)
r:off(rid)
```

### Breaking changes

- **`mc.players()` → `mc.players`** — now a strict read-only list property, not a function. Callers must use
  `mc.players` without parentheses.

### Other

- **`world.players` refactored**. It's now cached per-tick.
- **`mc.getWorld(name)` now also caches**.

## 0.10.0 — Hologram API

### New API

| Function                                | Description                                                        |
|-----------------------------------------|--------------------------------------------------------------------|
| `world:spawnHologram(pos, text, opts?)` | Spawns a `minecraft:text_display` entity; returns hologram wrapper |
| `mc.holograms`                          | List of all live holograms (property)                              |
| `mc.getHologram(uuid)`                  | Returns hologram by UUID, or `nil`                                 |

Hologram wrapper exposes r/w properties: `text`, `lines`, `alignment`, `billboard`,
`lineWidth`, `background`, `opacity`, `shadow`, `seeThrough`, `glowing`, `pos`,
plus `:setLine(n, text)` and `:destroy()` methods. Delegates to entity metatable
for `uuid`, `world`, `removed`, `pos` live proxy, `tags`, NBT read/write, etc.

```lua
local h = world:spawnHologram({x=0,y=64,z=0}, "Hello\nWorld", {billboard="center"})
h.lines = {"Line 1", "Line 2"}
h:setLine(1, "Updated")
mc.schedule(40, function() h:destroy() end)
```

### Notes

- All holograms are destroyed on `/ignis reload`.
- Per-player holograms deferred as future work (would need custom packet dispatch).

## 0.9.0 — Removed ByteBuddy, 6 new events (23 total)

### New events

| Event              | Cancellable | Args                         | Fires                                                            |
|--------------------|-------------|------------------------------|------------------------------------------------------------------|
| `entity_spawn`     | ❌           | `entity`                     | Any entity loads into a world                                    |
| `entity_despawn`   | ❌           | `entity`                     | Any entity unloads from a world                                  |
| `entity_death`     | ✅           | `entity`, `source`, `amount` | Any living entity is about to die (players + mobs)               |
| `player_join_init` | ✅           | `player`                     | Early join, player not fully loaded (renamed from `player_join`) |
| `player_join`      | ❌           | `player`                     | Post-load join, player fully ready in world                      |
| `player_respawn`   | ❌           | `player`, `wasDeath`         | Player respawns after death or end portal                        |

**Migration**: `player_join` was renamed to `player_join_init` (still cancellable, early). The new `player_join`
fires later when the player is fully in-world.

### Removed: `mc.observeHook` / `mc.removeHook` / `mc.clearHooks`

ByteBuddy (`byte-buddy` + `byte-buddy-agent`) was pulling ~4.3 MB into the output jar for a single
unstable API (`mc.observeHook`). Use `mc.on()` events instead.

### Other changes

- Deleted `LuaMixinManager.kt` (ByteBuddy — 152 lines)
- Output jar reduced from ~4.9 MB to ~839 KB

## 0.8.0 — Async API, PxLuaNova embedded, documentation site

### Async API

- Added `mc.fetch(url)` — coroutine-yielding HTTP requests via `HttpClient.sendAsync`
- Added `mc.sleep(ticks)` — coroutine-yielding timed delay via `Scheduler.schedule`

### PxLuaNova composite build

- Embedded PxLuaNova as a Gradle composite build (`pxluanova/`) — no more Maven Local dependency
- Dependency auto-substitution via `includeBuild 'pxluanova'` in `settings.gradle`

### Documentation site

- New Astro + Starlight documentation site at `site/` (brand: PxIgnis)
- 28 documentation pages covering all APIs

### Other

- `.gitignore` patterns fixed to match nested directories (trailing-slash form)
- General cleanup and minor improvements

## 0.7.0 — Mob AI, ByteBuddy hooks, sidebar rewrite, PxLuaNova migration

### Migration: LuaJ → PxLuaNova

- Using a custom fork of LuaJ with fixes & performance improvements.

### Breaking changes

- **Sidebar API enhanced** — `player.sidebar` property now returns a sidebar object with `title`/`lines` (r/w),
  `show()`/`hide()`/`destroy()`/`setLine(n, text)`, and `visible`/`lineCount` properties.
  Assignment with `{title, lines, visible}` creates or updates the sidebar.
  Sidebar no longer auto-restores on reconnect — script must re-create it.

### New Mob AI system

| API                                 | Description                                                                             |
|-------------------------------------|-----------------------------------------------------------------------------------------|
| `mc.registerBehaviour(id, fn)`      | Registers a named AI behaviour function                                                 |
| `mob:setAI("id")` / `mob:setAI(fn)` | Assigns behaviour by name or directly with a function. Persists on reload if ID is used |
| `mob:clearAI()`                     | Removes behaviour, restores vanilla AI                                                  |
| `mob.aiActive`                      | Whether a behaviour is currently active                                                 |

**Mob properties** (delegates to entity metatable for entity-level props):

| Property            | Type          | Notes                        |
|---------------------|---------------|------------------------------|
| `mob.isMob`         | bool          | Always `true`                |
| `mob.target`        | entity or nil | Attack target (r/w by UUID)  |
| `mob.speed`         | number        | Movement speed attribute     |
| `mob.pathRemaining` | 0–1           | Navigation progress fraction |
| `mob.pathFound`     | bool          | Whether a path is active     |

**Mob methods**:

| Method                                               | Signature                       |
|------------------------------------------------------|---------------------------------|
|                                                      |                                 |
| `mob:navigateTo(x, y, z)` / `mob:navigateTo(entity)` | Pathfind to position or entity  |
| `mob:stopNavigation()`                               | Cancel current path             |
| `mob:lookAt(x, y, z)` / `mob:lookAt(entity)`         | Turn toward position or entity  |
| `mob:moveToward(vec, speed)`                         | Direct movement toward position |
| `mob:jump()`                                         | Trigger jump                    |
| `mob:canSee(entity)`                                 | Line-of-sight check             |
| `mob:distanceTo(entity)` / `mob:distanceTo(vec)`     | Euclidean distance              |

`world:spawn()` and `mc.getEntity()` automatically return `MobWrapper` for `MobEntity` subtypes.

Built-in behaviours: `guard`, `pet`, `orbiter`, `statue`, `wander` (check `demo_ai.lua`).

### ByteBuddy runtime method hooks (experimental, unstable)

| Function                                  | Description                                  |
|-------------------------------------------|----------------------------------------------|
| `mc.observeHook(class, method, callback)` | Hooks a Java method at runtime via ByteBuddy |
| `mc.removeHook(class, method)` → bool     | Removes a hook                               |
| `mc.clearHooks()`                         | Removes all hooks                            |

Hooks are cleared on `/ignis reload` and server stop. Callback receives `(instance, args)`. Only single-overload methods
supported. May be removed in future versions.

### New Lua API

| Function                     | Description                                                    |
|------------------------------|----------------------------------------------------------------|
| `mc.runtimeNamespace`        | Current mapping namespace (e.g. `"named"` or `"intermediary"`) |
| `mc.mapped(className)`       | Map named class → runtime class name                           |
| `mc.getMetatable("sidebar")` | Sidebar shared metatable                                       |
| `mc.getMetatable("mob")`     | Mob shared metatable                                           |

`mc.runtimeNamespace` & `mc.mapped(className)` have no purpose btw, hooks map names automatically.

### Sidebar API

```lua
player.sidebar = { title = "Title", lines = {"Line 1", "Line 2"} }
local sb = player.sidebar
sb.title = "New Title"             -- update title
sb.lines = {"Line 1", "Line 2"}   -- replace all lines
sb:setLine(1, "Updated")           -- update specific line
sb:show() / sb:hide() / sb:destroy()
sb.visible / sb.lineCount          -- read-only properties
```

### Async API (mc.fetch / mc.sleep)

Coroutines are now supported!

| Function                                                     | Description                                                                                              |
|--------------------------------------------------------------|----------------------------------------------------------------------------------------------------------|
| `mc.fetch(url)`                                              | Simple HTTP GET, yields coroutine                                                                        |
| `mc.fetch({url, method?, headers?, body?, json?, timeout?})` | Full request table. `json` auto-encodes Lua table as JSON body. `body` and `json` are mutually exclusive |
| `mc.sleep(ticks)`                                            | Yields the coroutine for `ticks` ticks (20 = 1s), resumes on server thread                               |

`mc.fetch` returns a response table with a shared metatable:

| Field         | Description                                    |
|---------------|------------------------------------------------|
| `res.ok`      | `true` for 2xx                                 |
| `res.status`  | HTTP status code                               |
| `res.text`    | Raw body string                                |
| `res.headers` | Response headers table                         |
| `res.json`    | Parsed JSON. Throws `LuaError` on invalid JSON |
| `res.error`   | Set only on network failures                   |

---

## 0.6.0 — Vector arithmetic, Inventory/Container API, Raycast, shared metatables

### Breaking changes

- `Player.kt` → `PlayerWrapper.kt`, `World.kt` → `WorldWrapper.kt` (internal refactor, no Lua API change)
- `player.world:particle(id, x, y, z)` → `player.world:particle(id, vec(x, y, z), opts?)` (positional args replaced by
  vector + options table)
- Removed dead `coerce/KotlinToLua.kt`

### New vector API

- `vec(x, y, z)` global constructor with `+`, `-`, `*`, `/`, `unm`, `==`, `tostring` operators
- Component-wise for `v1 * v2`, scalar for `v / n`, both `v * n` and `n * v`
- Vector metatable accessible via `mc.getMetatable("vec")`

### New inventory / container API

| API                                            | Description                                             |
|------------------------------------------------|---------------------------------------------------------|
| `mc.createInventory(size)`                     | Creates a virtual SimpleInventory (9–54, multiple of 9) |
| `inv:getItem(slot)`, `inv:setItem(slot, item)` | Slot access (1-based)                                   |
| `inv:fill(item)`, `inv:clear()`                | Bulk ops                                                |
| `inv:open(player, title?)`                     | Opens chest screen → Container                          |
| `container:onClick(callback)`                  | Registers click handler (auto-locks inventory)          |
| `container:onClick(nil)`                       | Unlocks inventory                                       |
| `container:close()`                            | Closes the screen                                       |

### New raycast API

Both `entity:raycast(range)` and `world:raycast(start, dir, range)` now return a result table:

```lua
-- Block hit:
{ type = "block", blockPos = Vec(...), hit = Vec(...), side = "north", normal = Vec(...) }

-- Entity hit:
{ type = "entity", entity = EntityWrapper, hit = Vec(...) }
```

### New world methods

- `world:raycast(startVec, dirVec, range, includeFluids?, includeEntities?)`
- `world:playSound(id, x, y, z, volume?, pitch?)`
- `world:particle(id, pos, opts?)` — vector position, options table with `count`, `spread`, `speed`, `data`

### New `ItemStack` features

- Item wrappers now use shared metatable (`mc.getMetatable("item")`)
- `mc.createItem` full component table (name, lore, unbreakable, attackDamage, etc.)
- `ItemStackWrapper.toJson`/`fromJson` for serialization

### Other additions

- `nbtToLua` / `luaToNbt` utility functions in `Utils.kt`
- `chestgui.lua` — chest GUI library with grid positioning
- All wrappers now use **shared metatables** (one per type) — `__index`, `__newindex`, `__pairs` on the metatable,
  methods via `rawset`
- `player:damage(amount)`, `player:heal(amount)`, `player:give(id/count or ItemStack)`, `player:setItem(slot, item)`,
  `player:getItem(slot)`, `player:clear()`

---

## 0.5.1 — Rebuild

No API changes. CI fix for Modrinth publish.

---

## 0.5.0 — Entity/Structure/Sidebar/Metatable APIs, 10 new events

### New `mc.*` functions

| Function                     | Signature                                                     |
|------------------------------|---------------------------------------------------------------|
| `mc.getMetatable(name)`      | `"entity"\|"player"\|"world"\|"structure"` → shared metatable |
| `mc.loadStructure(id)`       | string → structure table                                      |
| `mc.loadStructureFile(path)` | file path → structure table                                   |
| `mc.getEntity(uuid)`         | string → entity table or nil                                  |
| `mc.dump(value, maxDepth?)`  | recursive table debug dump                                    |
| `mc.emit(event, ...)`        | programmatic event firing                                     |
| `mc.players`                 | property — list of online player tables (cached)              |
| `mc.onlineCount`             | property — number of online players                           |

### New entity methods

| Method                                                          | Signature                    | Notes                                             |
|-----------------------------------------------------------------|------------------------------|---------------------------------------------------|
| `entity:readNbt()`                                              | → table                      | Dump entity NBT to Lua table                      |
| `entity:writeNbt(t)`                                            | ← table                      | Write NBT back to entity                          |
| `entity:raycast(range, includeFluids?)`                         | → entity or `{x,y,z}` or nil | Hits entities before blocks                       |
| `entity:damage(amount, sourceEntity?)`                          | —                            | With optional damage source                       |
| `entity:addEffect(id, duration, amplifier?, particles?, icon?)` | → bool                       | Status effect                                     |
| `entity:removeEffect(id)`                                       | → bool                       |                                                   |
| `entity:hasEffect(id)`                                          | → bool                       |                                                   |
| `entity:setOnFireFor(ticks)`                                    | —                            |                                                   |
| `entity.removed`                                                | r/o bool                     | Whether entity is removed                         |
| `entity.pos.x/y/z`                                              | r/w now live                 | Previously snapshot; now reads/writes current pos |

### New player methods

| Method                                                         | Signature                                                            |
|----------------------------------------------------------------|----------------------------------------------------------------------|
| `player:sendActionBar(text)`                                   |                                                                      |
| `player:sendTitle(title, subtitle?, fadeIn?, stay?, fadeOut?)` |                                                                      |
| `player:playSound(id, volume?, pitch?)`                        |                                                                      |
| `player:getItem(slot)` → item table or nil                     |                                                                      |
| `player:setItem(slot, item)`                                   | item from `mc.createItem` or nil                                     |
| `player:clear()`                                               | Clear inventory                                                      |
| `player.sidebar`                                               | r/w property — set to `{title="...", lines={...}}` or `nil` to clear |
| `player.sidebar.title`                                         | r/w string                                                           |
| `player.sidebar[i]`                                            | r/w lines (1-indexed)                                                |

### New world methods

| Method                                               | Signature                            | Notes                                 |
|------------------------------------------------------|--------------------------------------|---------------------------------------|
| `world:particle(id, pos, opts)`                      | **Moved from `mc.particle`**         | Particle visible to all in that world |
| `world:broadcastInRange(text, pos, range, overlay?)` | **Moved from `mc.broadcastInRange`** |                                       |
| `world:getEntities(pos, radius, typeFilter?)`        | → table of entity tables             | Spatial entity query                  |

### Removed from `mc.*`

- `mc.particle(...)` → use `world:particle(...)`
- `mc.broadcastInRange(...)` → use `world:broadcastInRange(...)`

### New events (10 added, 16 total)

Cancellable:

- `player_block_break(player, pos, blockId)`
- `player_block_place(player, pos, blockId)`
- `player_use_item(player, hand, item, itemId)`
- `player_attack_entity(player, entity)`
- `player_interact_entity(player, entity)`
- `player_hurt(player, source, amount)`
- `entity_hurt(entity, source, amount)`

Non-cancellable:

- `player_damage(player, source, damageTaken, blocked)`
- `entity_damage(entity, source, damageTaken, blocked)`
- `player_kill(player, killedEntity, source)`

### New types/values

- **Structure table** — `.size` (vector), `:place(world, pos, opts?)` (rotation, mirror, on_entity)
- **Shared metatables** — `mc.getMetatable("entity"|"player"|"world"|"structure")`
- **`item.custom_model_data`** — now readable on item tables
- **`mc.createItem(id, {attackDamage = N})`** — new option to set attack damage

### Other

- `world:spawn(id, pos, overrides?)` now returns entity with all new methods (raycast, damage, effects, NBT)
- `entity.dir`, `entity.bodyDir` now return `{x,y,z}` vector tables (previously Java userdata)
- Player cache: `mc.players` and `world.players` reuse wrappers across lookups
- Sidebar persists across world changes and reconnects (restored 2 ticks after join)
- `player.block_break`/`player.block_place` migrated from mixins to Fabric API events

---

## 0.4.0 — World/Entity API, tags, item creation

### New `mc.*` functions

| Function                                 | Signature                                   |
|------------------------------------------|---------------------------------------------|
| `mc.world(name)`                         | string → world table                        |
| `mc.createItem(id, countOrTable?)`       | → item table                                |
| `mc.setBlock(x,y,z,block,world)`         | **Removed in 0.5.0** — use `world:setBlock` |
| `mc.getBlock(x,y,z,world)`               | **Removed in 0.5.0** — use `world:getBlock` |
| `mc.fill(x1,y1,x2,y2,z1,z2,block,world)` | **Removed in 0.5.0** — use `world:fill`     |

### New world methods

| Method                                                          | Notes             |
|-----------------------------------------------------------------|-------------------|
| `world:spawn(id, pos, overrides?)`                              | → entity table    |
| `world:setBlock(pos, blockId)`                                  |                   |
| `world:getBlock(pos)`                                           | → block id string |
| `world:fill(pos1, pos2, blockId)`                               |                   |
| `world.name`, `world.time`, `world.raining`, `world.thundering` | r/w properties    |

### New entity properties

Entity table returned by `world:spawn()` and `player` delegation:

| Property                                                                                                                                                                                    | Type              | Notes                                                   |
|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-------------------|---------------------------------------------------------|
| `uuid`                                                                                                                                                                                      | string            |                                                         |
| `type`                                                                                                                                                                                      | string            | e.g. `"minecraft:zombie"`                               |
| `name`, `displayName`, `customName`                                                                                                                                                         | string            |                                                         |
| `world`                                                                                                                                                                                     | table             | World wrapper (was string in 0.3.0)                     |
| `pos`                                                                                                                                                                                       | `{x,y,z}` vector  | r/w (snapshot in 0.4.0; live proxy in 0.5.0)            |
| `dir`, `bodyDir`                                                                                                                                                                            | `{x,y,z}` vector  |                                                         |
| `health`, `maxHealth`                                                                                                                                                                       | number            |                                                         |
| `fallDistance`, `fireTicks`                                                                                                                                                                 | number            |                                                         |
| `glowing`, `invulnerable`                                                                                                                                                                   | boolean           |                                                         |
| `isSneaking`, `isSprinting`                                                                                                                                                                 | boolean           |                                                         |
| `air`, `maxAir`                                                                                                                                                                             | number            |                                                         |
| `tags`                                                                                                                                                                                      | boolean proxy     | `pairs(entity.tags)`, `entity.tags["tag"] = true/false` |
| `speed`, `armor`, `attackDamage`, `maxHealth_attr`, `followRange`, `knockbackResistance`, `luck`, `horseJump`, `flyingSpeed`, `armorToughness`, `movementEfficiency`, `scale`, `stepHeight` | number            | Attribute accessors (r/w where vanilla permits)         |
| `mainhand`, `offhand`, `head`, `chest`, `legs`, `feet`                                                                                                                                      | item table or nil | Equipment slots (writable)                              |

### Player changes

- `player.world` now returns a world table (was a world name string)
- `player:give(id, count)` also accepts item table from `mc.createItem`
- All entity properties delegated to entity metatable (player inherits pos, health, tags, equipment, etc.)

### New command argument types

- `word` — single-word string (`StringArgumentType.word()`)

### Other

- Block IDs auto-prefixed with `minecraft:` if no namespace given
- `demo.lua` no longer requires `return {...}` at file end
- Shadow relocates `org.luaj` → `ru.pyxiion.lib.luaj` and Permissions API

---

## 0.3.0 — Scheduler, teleport fix, Lua arg fallback

### New `mc.*` functions

| Function                                                    | Signature                    |
|-------------------------------------------------------------|------------------------------|
| `mc.schedule(delayTicks, callback)`                         | → task id                    |
| `mc.scheduleRepeating(delayTicks, intervalTicks, callback)` | → task id                    |
| `mc.cancelTask(id)`                                         | → bool                       |
| `mc.data`, `player.data`                                    | Persistent key-value storage |

### Events

- `server_start`, `server_stop`
- `player_join(player)` — cancellable
- `player_leave(player)`, `player_death(player, source, message)`
- `player_chat(player, message)` — cancellable

### Player (initial API)

- `player:send(msg)`, `player:teleport(x,y,z)`, `player:kick(reason?)`
- `player:give(id, count)`, `player:damage(amount)`
- `player:getInventory()` → table of item stacks
- `player:getBlockPos()` → `{x,y,z}`
- `player.name`, `player.uuid`, `player.world`, `player.pos` (read-only snapshot)
- `player.health` (r/w), `player.displayName` (r/w)

### Commands

- `register(syntax, handler, permission?)` — literal/arg syntax with `<name:type>` and `[optional]`
- Types: `text`, `player` (alias `target`), `int`, `double`, `float`, `bool`, `block_pos`, `choice=a,b,c`
- Reserved commands: `stop`, `reload`, `op`, `deop`, `ban`, `ban-ip`, `pardon`, `pardon-ip`, `save-all`, `save-on`,
  `save-off`, `whitelist`, `pxrp`

### Storage

- JSON storage: `mc.data` → global, `player.data` → per-player
- Saved on server stop, player disconnect, `/ignis reload`
- Nested tables require re-assignment (`data.nested = t`)

### Other

- `require "format"` — `format(template)`, `broadcastFormat(template)`
- `require "simple"` — `registerSimple(syntax, template, range?, overlay?)`
- `Vec(x, y, z)` constructor with arithmetic metamethods
