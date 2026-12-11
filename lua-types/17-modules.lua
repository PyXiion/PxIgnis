---@meta

-- Bundled Lua libraries, accessed via `require("core:...")`.

---@class FormatLib
---@overload fun(template: string): fun(args?: table): string
local Format = {}

---Compiles `template` once and returns `render(args) -> string`. Template language: /libraries/format.
---@param template string
---@return fun(args?: table): string
function Format.__call(template) end

---A read-only `Ref<string>` that re-renders when a Ref read by a placeholder changes.
---@param template string
---@param args? table
---@return Ref<string>
function Format.computed(template, args) end

---Returns `fn(args)` that renders `template` and broadcasts it to chat.
---@param template string
---@return fun(args?: table)
function Format.broadcast(template) end

---@class SimpleLib
local Simple = {}

---Command registration. `template` is rendered with `p` (the executing player) and one entry per `<name:type>`
---argument; `p` is reserved. See /libraries/simple.
---@param syntax string       -- must contain at least one <name:type> argument
---@param template string     -- Format template
---@param range? number       -- broadcast range; nil for global
---@param overlay? boolean  -- true = action bar instead of chat
function Simple.register(syntax, template, range, overlay) end

---@class ChestGui
local ChestGui = {}

---Creates a new chest GUI. Returns an object with a grid API.
---@param rows integer  -- 1..6
---@param title? string
---@return ChestGuiInstance
function ChestGui.create(rows, title) end

---@class ChestGuiInstance
---@field rows integer
---@field cols integer  -- always 9
---@field onClick? fun(player: Player, slot: integer, clickType: string, slotItem: Item|nil, cursorItem: Item|nil):boolean|nil
local ChestGuiInstance = {}

---Opens the GUI for the given player.
---@param player Player
---@return Container
function ChestGuiInstance:open(player) end

---@param player Player
function ChestGuiInstance:close(player) end

---Changes the title used by the next `open`.
---@param title string
function ChestGuiInstance:setTitle(title) end

---Sets the item in a slot.
---@param row integer
---@param col integer
---@param item? Item
function ChestGuiInstance:setItem(row, col, item) end

---@param row integer
---@param col integer
---@return Item|nil
function ChestGuiInstance:getItem(row, col) end

function ChestGuiInstance:fill(item) end

function ChestGuiInstance:clear() end

---@class FxNode

---@class FxCtx
---@field world World
---@field origin Vec
---@field forward Vec  -- horizontal unit vector
---@field right Vec    -- horizontal unit vector
---@field viewers? Player|Player[]
local FxCtx = {}

---@param particle Particle
---@param pos Vec|Vec3Like
---@param opts? EmitOpts
function FxCtx:emit(particle, pos, opts) end

---@param particle Particle
---@param positions (Vec|Vec3Like)[]
---@param opts? EmitOpts
function FxCtx:emitMany(particle, positions, opts) end

---@class FxShapeOpts
---@field particle Particle
---@field duration? integer
---@field emit? EmitOpts
---@field radius? number
---@field points? integer
---@field spin? number

---@class FxHandle
---@field done boolean
local FxHandle = {}

---Ends the effect. Returns false if it had already finished.
---@return boolean
function FxHandle:stop() end

---Suspends the calling coroutine until the effect finishes or is stopped.
function FxHandle:wait() end

---@class FxPlayOpts
---@field at Vec|Entity|Player
---@field world? World       -- required with a Vec `at`
---@field follow? boolean    -- entity `at` only
---@field viewers? Player|Player[]

---@class FxLib
local Fx = {}

---@param list FxNode[]
---@return FxNode
function Fx.seq(list) end

---@param list FxNode[]
---@return FxNode
function Fx.par(list) end

---@param ticks integer  -- >= 1
---@return FxNode
function Fx.wait(ticks) end

---@param n integer  -- >= 1
---@param node FxNode
---@return FxNode
function Fx.times(n, node) end

---@param node FxNode
---@return FxNode
function Fx.loop(node) end

---@param opts { offset?: Vec, viewers?: Player|Player[] }
---@param node FxNode
---@return FxNode
function Fx.with(opts, node) end

---`factory()` runs once per start of the effect and returns `step(ctx)`, which runs once per tick.
---Return `true` from `step` to finish; otherwise it runs until stopped. Neither may yield.
---@param factory fun(): fun(ctx: FxCtx): boolean|nil
---@return FxNode
function Fx.effect(factory) end

---`fn(ctx, k)` runs once per tick with k = 0, 1, 2, ... for the current run. Ends after `ticks` ticks,
---or runs until stopped when `ticks` is nil. Must not yield.
---@param fn fun(ctx: FxCtx, k: integer)
---@param ticks? integer
---@return FxNode
function Fx.ticking(fn, ticks) end

---@param opts FxShapeOpts
---@return FxNode
function Fx.circle(opts) end

---@param opts FxShapeOpts
---@return FxNode
function Fx.sphere(opts) end

---Sphere growing from 0 to `radius` over `duration` ticks.
---@param opts FxShapeOpts
---@return FxNode
function Fx.burst(opts) end

---@param opts { particle: Particle, to: Vec|Entity, step?: number, duration?: integer, emit?: EmitOpts }
---@return FxNode
function Fx.line(opts) end

---@param opts FxShapeOpts|{ height?: number, strands?: integer, turns?: number }
---@return FxNode
function Fx.helix(opts) end

---@param node FxNode
---@param opts FxPlayOpts
---@return FxHandle
function Fx.play(node, opts) end

---`require "async"`. Only `sleep` and `fetch` are typed here; see
---https://ignis.pyxiion.ru/reference/async-api for tasks, promises and `async.parallel`.
---@class AsyncLib
local Async = {}

---Yields the current coroutine for the given number of server ticks.
---Valid in command/event handlers, scheduler callbacks and async tasks.
---@param ticks integer
function Async.sleep(ticks) end

---Performs an HTTP request, yielding the current coroutine until it completes.
---@param request string|FetchRequest
---@return FetchResult
function Async.fetch(request) end

-- `require "core:dialog"`: server dialogs. See /libraries/dialog.

---A piece of a dialog made by the constructors of `DialogLib`.
---@class DialogEntry

---@class DialogItemOpts
---@field tooltip? boolean      -- show the item tooltip on hover (default true)
---@field decorations? boolean  -- show count and durability (default true)
---@field width? integer
---@field height? integer

---@class DialogTextOpts
---@field max? integer      -- maximum length (default 32)
---@field initial? string
---@field lines? integer    -- makes the field multi-line, with this many lines at most
---@field height? integer   -- height of a multi-line field
---@field width? integer
---@field hideLabel? boolean

---@class DialogNumberOpts
---@field step? number
---@field initial? number
---@field format? string    -- translation key of the label, e.g. "options.generic_value"
---@field width? integer

---@class DialogOptionOpts
---@field initial? string   -- an option id
---@field width? integer
---@field hideLabel? boolean

---@class DialogButtonOpts
---@field tooltip? string|TextComponent
---@field width? integer
---@field after? '"wait"'|'"keep"'|'"close"'  -- what happens to the dialog after the click (default "wait" = closed
---                                           -- unless the handler shows another one; "keep" leaves it open)

---@class DialogSpec
---@field title string|TextComponent
---@field externalTitle? string  -- the name on the pause-menu button
---@field canEscape? boolean     -- default true
---@field columns? integer       -- button columns
---@field body? (string|DialogEntry|false)[]
---@field inputs? (DialogEntry|false)[]
---@field buttons? (DialogEntry|false|nil)[]
---Called once when the dialog ends without a button: "escape", "replaced", "leave", "reload", "closed" or "invalid".
---@field onClose? fun(target: Player|Connection, reason: string)

---@class DialogLib
local Dialog = {}

---Shows a dialog; the previous dialog of this player from this library ends ("replaced").
---@param player Player
---@param spec DialogSpec
---@overload fun(connection: Connection, spec: DialogSpec): boolean  -- during `player.connect`: selects the dialog (sent after the dispatch) and returns false when one is already selected; inside a button callback: schedules the follow-up
function Dialog.show(player, spec) end

---Closes the player's dialog from this library ("closed").
---@param player Player
function Dialog.close(player) end

---An item in the body, with an optional description.
---@param stack Item|string
---@param text? string
---@param opts? DialogItemOpts
---@return DialogEntry
function Dialog.item(stack, text, opts) end

---@param key string
---@param label string
---@param opts? DialogTextOpts
---@return DialogEntry
function Dialog.text(key, label, opts) end

---@param key string
---@param label string
---@param min number
---@param max number
---@param opts? DialogNumberOpts
---@return DialogEntry
function Dialog.number(key, label, min, max, opts) end

---@param key string
---@param label string
---@param options { [1]: string, [2]: string }[]  -- { id, label } pairs
---@param opts? DialogOptionOpts
---@return DialogEntry
function Dialog.option(key, label, options, opts) end

---@param key string
---@param label string
---@param opts? { initial?: boolean }
---@return DialogEntry
function Dialog.bool(key, label, opts) end

---A button whose handler gets the player (or the connection, before the world) and the checked input values by key.
---@param label string|TextComponent  -- a string, or a component: `{ text = "", extra = { Dialog.sprite(...), " Buy" } }`
---@param fn fun(target: Player|Connection, values: table)
---@param opts? DialogButtonOpts
---@return DialogEntry
function Dialog.button(label, fn, opts) end

---A button that runs a command as the player (their own permissions, no confirmation screen).
---@param label string|TextComponent
---@param command string
---@param opts? DialogButtonOpts
---@return DialogEntry
function Dialog.command(label, command, opts) end

---A button that opens a URL on the client.
---@param label string|TextComponent
---@param url string
---@return DialogEntry
function Dialog.link(label, url) end

---A button that copies text to the client's clipboard.
---@param label string|TextComponent
---@param text string
---@return DialogEntry
function Dialog.copy(label, text) end

---An icon for a text component (a button label's `extra`): `{ type = "object", atlas, sprite }`. `atlas` defaults to
---"minecraft:items" (item icons); use "minecraft:blocks" for block textures.
---@param sprite string  -- e.g. "minecraft:item/diamond"
---@param atlas? string
---@return TextComponent
function Dialog.sprite(sprite, atlas) end
