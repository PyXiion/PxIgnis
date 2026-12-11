---@meta

-- `require "core:ui3d"`: in-world UI panels. See /libraries/ui3d/.

---A prop value: plain, a `Ref` or a function (computed; re-run when the refs it reads change).
---@alias Ui3dProp<T> T|Ref<T>|fun():T

---@class Ui3dNode  -- descriptor returned by the constructors; instantiated by `panel`

---Style fields of one interaction state (`hover`, `press`, `disabled`).
---@class Ui3dStateStyle
---@field bg? integer          -- ARGB
---@field fg? integer          -- ARGB
---@field on? integer          -- toggle: track colour while on
---@field scale? number
---@field z? number            -- lift towards the viewer, blocks

---A named style. `sound` is read from the base style only, never from a state table.
---@class Ui3dStyle : Ui3dStateStyle
---@field hover? Ui3dStateStyle
---@field press? Ui3dStateStyle
---@field disabled? Ui3dStateStyle
---@field sound? Ui3dSound

---Sounds of an interactive widget; an id, or `false` for none.
---@class Ui3dSound
---@field hover? string|false      -- when a player starts pointing at the widget
---@field press? string|false      -- on a click
---@field disabled? string|false   -- on a click of a disabled widget
---@field volume? number
---@field pitch? number

---@class Ui3dCommon
---@field id? string
---@field w? Ui3dProp<number>
---@field h? Ui3dProp<number>
---@field grow? Ui3dProp<number|boolean>
---@field style? Ui3dProp<string>

---@class Ui3dContainerProps : Ui3dCommon
---@field gap? Ui3dProp<number>
---@field pad? Ui3dProp<number>
---@field align? Ui3dProp<"stretch"|"start"|"center"|"end">

---@class Ui3dLabelProps : Ui3dCommon
---@field [1]? Ui3dProp<string|number>|Ui3dNode   -- more values, or an icon, make one line with inline icons; a string with `args` is a `core:format` template
---@field text? Ui3dProp<string|number>
---@field args? table<string, any>     -- template values, each plain, a `Ref` or a function
---@field size? Ui3dProp<number>       -- line height in blocks (default 0.2)
---@field fg? Ui3dProp<integer>

---@class Ui3dTextProps : Ui3dLabelProps
---@field align? Ui3dProp<"left"|"center"|"right">
---@field wrap? Ui3dProp<boolean>      -- word-wrap a plain `text` to the width the parent gives (not text with icons)
---@field maxLines? Ui3dProp<integer>  -- with `wrap`: cut after this many lines, the last ends with "…"

---Accepted panel input. Main-hand use and attack are distinct; off-hand use never fires a widget.
---@class Ui3dInputEvent
---@field action "use"|"attack"
---@field hand? "main"          -- absent on attack; the vanilla packet has no hand field
---@field hit Vec3Like          -- actual ray/plane point, in world coordinates
---@field distance number       -- from the player's eye to hit in blocks
---@field x number              -- panel coordinate from the left in blocks
---@field y number              -- panel coordinate from the top in blocks

---@class Ui3dButtonProps : Ui3dLabelProps
---@field bg? Ui3dProp<integer>
---@field disabled? Ui3dProp<boolean>
---@field onClick? fun(player: Player, event: Ui3dInputEvent)

---@class Ui3dBarProps : Ui3dCommon
---@field [1]? Ui3dProp<number>
---@field value? Ui3dProp<number>      -- 0..1
---@field bg? Ui3dProp<integer>
---@field fg? Ui3dProp<integer>

---@class Ui3dToggleProps : Ui3dCommon
---@field [1]? Ref<boolean>|boolean
---@field value? Ref<boolean>|Ui3dProp<boolean>
---@field disabled? Ui3dProp<boolean>
---@field onChange? fun(value: boolean, player: Player, event: Ui3dInputEvent)
---@field bg? Ui3dProp<integer>        -- track colour while off
---@field on? Ui3dProp<integer>        -- track colour while on
---@field fg? Ui3dProp<integer>        -- knob

---@class Ui3dIconProps : Ui3dCommon
---@field [1]? string                  -- a name from `theme.icons`; becomes `name`
---@field name? string                 -- `theme.icons` entry; the other fields override it
---@field item? Ui3dProp<string>       -- sprite `ns:item/<path>` in the `minecraft:items` atlas
---@field sprite? Ui3dProp<string>
---@field atlas? Ui3dProp<string>      -- default "minecraft:items"
---@field glyph? Ui3dProp<string>
---@field font? Ui3dProp<string>
---@field head? Player|string|table    -- player, name or profile table
---@field hat? Ui3dProp<boolean>       -- head: second skin layer (default true)
---@field model? Ui3dProp<boolean>     -- item: 3D item display
---@field size? Ui3dProp<number>       -- line height in blocks (default 0.2)
---@field fg? Ui3dProp<integer>        -- glyph colour, ARGB

---@class Ui3dIconDef
---@field item? string
---@field sprite? string
---@field atlas? string
---@field glyph? string
---@field font? string
---@field head? Player|string|table
---@field hat? boolean
---@field model? boolean
---@field size? number
---@field fg? integer

---@class Ui3dPanelOpts
---@field at Vec|Vec3Like          -- panel centre
---@field facing? "north"|"south"|"east"|"west"   -- direction the front faces (default "south")
---@field width? number
---@field height? number
---@field world? World             -- default: the overworld
---@field theme? table<string, Ui3dStyle>|{icons: table<string, Ui3dIconDef>}  -- plus `icons` by name
---@field reach? number            -- hover/click distance (default 8)
---@field range? number            -- per-player panels: players within this distance get a tree (default 24)
---@field input? "both"|"use"|"attack" -- accepted widget input (default "both"), off-hand use is always ignored

---@class Ui3dWidget
---@field id? string
---@field kind string
---@field p table                  -- current resolved props
---@field rect {x:number,y:number,w:number,h:number}  -- layout rectangle, blocks from the panel's top-left corner
local Ui3dWidget = {}

---Sets props to plain values and refreshes the displays.
---@param props table
function Ui3dWidget:set(props) end

---@class Ui3dPanel
local Ui3dPanel = {}

---The widget with `id`. Per-player panels need the player.
---@param id string
---@param player? Player
---@return Ui3dWidget|nil
function Ui3dPanel:get(id, player) end

---Returns a snapshot of the resolved frame (even for natural-size panels).
---A per-player panel needs the player; nil if its instance does not exist.
---@param player? Player
---@return Ui3dFrame|nil
function Ui3dPanel:frame(player) end

---Removes every display and disconnects every binding.
function Ui3dPanel:remove() end

---@class Ui3dFrame
---@field o Vec3Like
---@field r Vec3Like
---@field u Vec3Like
---@field n Vec3Like
---@field w number
---@field h number
---@field q Quat|QuatLike        -- rotation quaternion of the displays (`math.quat`)

---A laid-out widget tree node (`ui.layout` sets `rect`).
---@class Ui3dLayoutNode
---@field kind string
---@field p table
---@field children Ui3dLayoutNode[]
---@field rect? {x:number,y:number,w:number,h:number}

---@class Ui3dLib
local Ui3dLib = {}

---@param opts Ui3dPanelOpts
---@return fun(tree: Ui3dNode|Ui3dNode[]|fun(player: Player): Ui3dNode): Ui3dPanel
function Ui3dLib.panel(opts) end

---@param props Ui3dContainerProps|table
---@return Ui3dNode
function Ui3dLib.col(props) end
---@param props Ui3dContainerProps|table
---@return Ui3dNode
function Ui3dLib.row(props) end
---@param props Ui3dContainerProps|table
---@return Ui3dNode
function Ui3dLib.stack(props) end

---`ui.text("Score: {score}", { score = score })`: a `core:format` template; Refs and functions in `args` keep the
---text in sync. A Ref or function as the only argument is shown as it is.
---@overload fun(template: string, args?: table): Ui3dNode
---@param props Ui3dProp<string|number>|Ui3dTextProps
---@return Ui3dNode
function Ui3dLib.text(props, args) end
---`ui.button("Buy {price}", { price = price })`, a template like `ui.text`; props form `{ template, args = {...} }`.
---@overload fun(template: string, args?: table): Ui3dNode
---@param props Ui3dButtonProps
---@return Ui3dNode
function Ui3dLib.button(props, args) end
---`ui.icon "coin"` (a name from `theme.icons`), or the sources as fields: `ui.icon { item = | sprite = | glyph = | head = }`.
---@param props string|Ui3dIconProps
---@return Ui3dNode
function Ui3dLib.icon(props) end
---`ui.item "minecraft:diamond"` = `ui.icon { item = id }`; `ui.item { id, model = true, size = }` takes the fields too.
---@param props string|Ui3dIconProps
---@return Ui3dNode
function Ui3dLib.item(props) end
---`ui.head(player)` = `ui.icon { head = player }`; `ui.head { player, hat = false }` takes the fields too.
---@param props Player|string|table|Ui3dIconProps
---@return Ui3dNode
function Ui3dLib.head(props) end
---@param props Ui3dBarProps
---@return Ui3dNode
function Ui3dLib.bar(props) end
---@param props Ui3dToggleProps
---@return Ui3dNode
function Ui3dLib.toggle(props) end
---Empty spacer.
---@param props Ui3dCommon
---@return Ui3dNode
function Ui3dLib.box(props) end

---@param cond Ui3dProp<any>
---@param node Ui3dNode
---@return Ui3dNode
function Ui3dLib.show(cond, node) end

---@generic T
---@param list T[]|Ref<T[]>|fun():T[]
---@param keyFn fun(item: T, index: integer): string|number  -- unique within the list
---@param fn fun(item: T, index: integer): Ui3dNode          -- runs once per key, when the key first appears
---@return Ui3dNode
function Ui3dLib.each(list, keyFn, fn) end

---@class Ui3dListProps : Ui3dCommon
---@field rows integer                                     -- rows shown: a whole number from 1
---@field items Ui3dProp<any[]>                            -- array table, Ref or function
---@field scroll? Ref<integer>                             -- zero-based index of the first row; `ref.new(0)` when omitted
---@field key? fun(item: any, index: integer): string|number  -- default: the 1-based index; a row is rebuilt when its item is replaced
---@field render fun(item: any, index: integer): Ui3dNode

---@class Ui3dScrollbarProps : Ui3dCommon
---@field scroll Ref<integer>                              -- the `scroll` of the list it shows
---@field total Ui3dProp<integer>                          -- number of items
---@field rows integer                                     -- the list's `rows`
---@field w? number                                        -- track width in blocks (default 0.1)

---The window of `rows` items from `scroll` on, as a column of rows. Only the rows of the window exist. See /libraries/ui3d/list.
---@param props Ui3dListProps
---@return Ui3dNode
function Ui3dLib.list(props) end

---Where the window of `rows` sits among `total` items: a track with a thumb. Display only.
---@param props Ui3dScrollbarProps
---@return Ui3dNode
function Ui3dLib.scrollbar(props) end

---Default theme merged with `user`.
---@param user? table<string, Ui3dStyle>
---@return table<string, Ui3dStyle>
function Ui3dLib.theme(user) end

---@param theme table<string, Ui3dStyle>
---@param name string
---@param state? "hover"|"press"|"disabled"
---@return Ui3dStyle
function Ui3dLib.resolveStyle(theme, name, state) end

---Panel frame: centre `at`, facing, size in blocks.
---@param at Vec|Vec3Like
---@param facing "north"|"south"|"east"|"west"
---@param w number
---@param h number
---@return Ui3dFrame
function Ui3dLib.frame(at, facing, w, h) end

---Ray vs panel: layout coordinates (blocks from the top-left, y down) and ray distance, or nil.
---@param frame Ui3dFrame
---@param eye Vec|Vec3Like
---@param dir Vec|Vec3Like
---@param range? number
---@return number? x, number? y, number? t
function Ui3dLib.project(frame, eye, dir, range) end

---Lays `root` out in a `w` x `h` box (nil: the natural size) and sets `rect` on every node. Returns the size used.
---@param root Ui3dLayoutNode
---@param w? number
---@param h? number
---@return number w, number h
function Ui3dLib.layout(root, w, h) end

---The interactive node under layout point `x, y`; later siblings win.
---@param node Ui3dLayoutNode
---@param x number
---@param y number
---@return Ui3dLayoutNode?
function Ui3dLib.hit(node, x, y) end

---World offset from the panel centre of the point `u` right, `v` up, `z` in front.
---@param frame Ui3dFrame
---@param u number
---@param v number
---@param z number
---@return Vec3Like
function Ui3dLib.offset(frame, u, v, z) end

---Children of `node` with `show`/`each` groups flattened into their parent.
---@param node Ui3dLayoutNode
---@param out? Ui3dLayoutNode[]
---@return Ui3dLayoutNode[]
function Ui3dLib.flat(node, out) end

---Sprite of an item id: `ns:path` -> `ns:item/path`.
---@param id string
---@return string
function Ui3dLib.itemSprite(id) end

---Icon fields of `spec`, with the `theme.icons[spec.name]` entry as the base when it has a `name`.
---@param spec Ui3dIconProps|Ui3dIconDef
---@param theme? table
---@return Ui3dIconDef
function Ui3dLib.resolveIcon(spec, theme) end

---Text component of a resolved icon spec.
---@param spec Ui3dIconDef
---@return table
function Ui3dLib.iconComponent(spec) end

---Word wrap as `ui.text { wrap = true }` does it: `\n` breaks, long words are split, `maxLines` cuts with `…`.
---`maxWidth` in blocks (nil: only `\n` breaks), `opts.size` the text size (default 0.2). Returns the lines and the
---width of the widest one in blocks. Widths are the vanilla font's glyph advances, as in rendering (`§` codes none).
---@param text string
---@param maxWidth? number
---@param opts? {size?: number, maxLines?: integer}
---@return string[] lines
---@return number width
function Ui3dLib.wrapText(text, maxWidth, opts) end

---Width in blocks of a line of text parts (strings and icon descriptors) at text size `size`.
---@param parts (string|table)[]
---@param size number
---@return number
function Ui3dLib.partsWidth(parts, size) end
