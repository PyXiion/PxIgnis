-- core:ui3d.dsl — internal part of core:ui3d (not public API): the descriptor constructors (`ui.col`, `ui.text`, ...).
-- They build plain tables; nothing is drawn until a panel instantiates them.

local ref = require "core:ref"
local format = require "core:format"
local scrolling = require "core:ui3d.scroll"

local ui = {}

-- ── Descriptors (the DSL) ──────────────────────────────────────────────

local function container(kind)
    return function(props)
        local d = { kind = kind, children = {} }
        for k, v in pairs(props) do
            if type(k) == "number" then d.children[#d.children + 1] = v else d[k] = v end
        end
        return d
    end
end

ui.col, ui.row, ui.stack = container("col"), container("row"), container("stack")

local function leaf(kind, primary)
    return function(props)
        if type(props) ~= "table" or ref.isRef(props) then props = { props } end
        local d = { kind = kind }
        for k, v in pairs(props) do d[k] = v end
        if d[1] ~= nil then d[primary], d[1] = d[1], nil end
        return d
    end
end

-- text and button: one content value (string, Ref or function) is the `text` prop; several values, or an icon among
-- them, are `parts`, shown as one line of text with the icons inline. Every string is a `core:format` template over
-- `args` (`ui.text("HP: {hp}", { hp = hp })`); a template with args follows the Refs and functions it reads. A Ref or
-- function used as the content is shown as it is.
local function templated(str, args)
    local render = format(str)
    if args == nil then return render({}) end
    return function() return render(args) end
end

local function textual(kind)
    return function(props, args)
        if type(props) == "string" then
            if args ~= nil and type(args) ~= "table" then
                error("ui." .. kind .. "(template, args): args must be a table", 2)
            end
            props = { props, args = args }
        elseif args ~= nil then
            error("ui." .. kind .. ": args go with a template string", 2)
        end
        if type(props) ~= "table" or ref.isRef(props) then props = { props } end
        local d, parts = { kind = kind }, {}
        for k, v in pairs(props) do
            if type(k) ~= "number" and k ~= "args" then d[k] = v end
        end
        for i = 1, #props do
            local part = props[i]
            if type(part) == "string" then part = templated(part, props.args) end
            parts[i] = part
        end
        if #parts == 1 and (type(parts[1]) ~= "table" or ref.isRef(parts[1])) then
            d.text = parts[1]
        elseif #parts > 0 then
            d.parts = parts
        end
        return d
    end
end

--- `ui.text(template, args?)`, `ui.text(ref | fn)`, or `ui.text { template, args = {}, size =, fg =, align = }`;
--- `ui.text { "Price: ", ui.icon "coin", " {price}", args = { price = price } }` is one line with an inline icon.
ui.text = textual("text")
--- `ui.button(template, args?)` or `ui.button { template, args = {}, onClick = fn(player), style =, disabled = }`;
--- the label takes parts like `ui.text`.
ui.button = textual("button")

--- Icon: `ui.icon "coin"` (a name from `theme.icons`), `ui.icon { "coin", size = }`, or the sources as fields:
--- `ui.icon { item = | sprite =, atlas = | glyph =, font = | head = player|profile, hat =, model = true, size = }`.
local function iconOf(props, field)
    if type(props) ~= "table" then props = { props } end
    local d = { kind = "icon" }
    for k, v in pairs(props) do d[k] = v end
    if d[1] ~= nil then d[field], d[1] = d[1], nil end
    return d
end

function ui.icon(props) return iconOf(props, "name") end
--- `ui.item "minecraft:diamond"` is `ui.icon { item = id }`; `ui.item { "minecraft:diamond", model = true }` takes fields too.
function ui.item(props) return iconOf(props, "item") end
--- `ui.head(player)` is `ui.icon { head = player }`; `ui.head { player, hat = false }` takes fields too. A table with no
--- first entry is a profile.
function ui.head(props)
    if type(props) == "table" and props[1] == nil then return { kind = "icon", head = props } end
    return iconOf(props, "head")
end
--- `ui.bar { value = 0..1 }`.
ui.bar = leaf("bar", "value")
--- `ui.toggle { value = ref|bool, onChange = fn(new, player) }`.
ui.toggle = leaf("toggle", "value")
--- Empty spacer: `ui.box { w =, h =, grow = }`.
ui.box = leaf("box", "w")

--- Shows `node` while `cond` (value, Ref or function) is truthy.
function ui.show(cond, node)
    return { kind = "show", dyn = true, source = cond, node = node }
end

--- `ui.each(list, keyFn, fn)`: one node per key. `keyFn(item, index)` gives a string or number, unique in the list;
--- `fn(item, index)` builds the descriptor of a key once, when the key first appears. A key that stays keeps its node
--- through list changes, so its props follow the Refs they read, not the `item` or `index` it was built with.
function ui.each(list, keyFn, fn)
    if type(keyFn) ~= "function" or type(fn) ~= "function" then
        error("ui3d: ui.each(list, keyFn, fn) takes a key function and a builder", 2)
    end
    return { kind = "each", dyn = true, source = list, key = keyFn, fn = fn }
end

-- ── Lists and scrollbars ───────────────────────────────────────────────

-- Width of a scrollbar track in blocks, unless `w` says otherwise.
local SCROLLBAR_W = 0.1

-- A count of rows is a whole number from 1.
local function checkRows(what, rows)
    if type(rows) ~= "number" or rows < 1 or rows % 1 ~= 0 then
        error("ui3d: " .. what .. ": rows must be a whole number from 1", 3)
    end
end

-- The props that are not the widget's own (`id`, `w`, `grow`, ...) go to its node.
local function commonOf(d, props, own)
    for k, v in pairs(props) do
        if not own[k] then d[k] = v end
    end
    return d
end

local LIST_OWN = { rows = true, items = true, scroll = true, key = true, render = true }
local SCROLLBAR_OWN = { scroll = true, total = true, rows = true }

--- `ui.list { rows =, items =, scroll = ref?, key = fn(item, i)?, render = fn(item, i) }`: the `rows` items from
--- `scroll` on, as a column. `items` is a table, Ref or function; `scroll` is a Ref holding the zero-based index of the
--- first row (`ref.new(0)` when omitted) and is clamped to the items as they change. `i` is the 1-based position in
--- `items`; the default `key` is that position. Only the rows of the window exist: nothing outside it is drawn.
function ui.list(props)
    checkRows("ui.list", props.rows)
    if props.items == nil or type(props.render) ~= "function" then
        error("ui3d: ui.list { rows =, items =, render = fn(item, i) }", 2)
    end
    if props.scroll ~= nil and not ref.isRef(props.scroll) then error("ui3d: ui.list: scroll must be a Ref", 2) end
    local spec = {
        rows = props.rows, items = props.items, scroll = props.scroll or ref.new(0), key = props.key,
        render = props.render,
    }
    return commonOf({ kind = "col", children = {}, list = spec }, props, LIST_OWN)
end

--- `ui.scrollbar { scroll = ref, total = n|ref|fn, rows =, w = 0.1 }`: where the window of `rows` sits among `total`
--- items. A track `w` blocks wide with a thumb of `rows` parts, moved by `scroll`. Display only; it stretches to the
--- height of its row or column.
function ui.scrollbar(props)
    checkRows("ui.scrollbar", props.rows)
    if not ref.isRef(props.scroll) or props.total == nil then
        error("ui3d: ui.scrollbar { scroll = ref, total = n|fn, rows = n }", 2)
    end
    local rows, w = props.rows, props.w or SCROLLBAR_W
    local function spacer(above)
        return function()
            local a, b = scrolling.bar(scrolling.valueOf(props.total), rows, scrolling.valueOf(props.scroll))
            if above then return a end
            return b
        end
    end
    return commonOf({ kind = "stack", children = {
        ui.box { w = w, style = "scrollbar" },
        ui.col { w = w,
            ui.box { grow = spacer(true) },
            ui.box { w = w, style = "scrollbar_thumb", grow = rows },
            ui.box { grow = spacer(false) },
        },
    } }, props, SCROLLBAR_OWN)
end

return ui
