-- core:format: string templates. The template language and API are documented at https://ignis.pyxiion.ru/libraries/format.
local ref = require("core:ref")

local MAX_CACHED = 256
local MAX_UNWRAP = 32

local cache, cached = {}, 0

-- A Ref yields its value (tracked inside effects), a function its result; repeated until neither.
local function unwrap(v)
    for _ = 1, MAX_UNWRAP do
        if ref.isRef(v) then
            v = v:get()
        elseif type(v) == "function" then
            v = v()
        else
            return v
        end
    end
    error("format: a value keeps unwrapping into another ref or function", 0)
end

-- `a.b.c` read from `args`, unwrapping at every segment (including the last).
local function read_path(args, path, parts)
    local v = args
    for i = 1, #parts do
        v = unwrap(v)
        if v == nil then
            error(string.format("format: cannot read '%s' in '{%s}': %s is nil", parts[i], path,
                i == 1 and "the argument table" or "'" .. table.concat(parts, ".", 1, i - 1) .. "'"), 0)
        end
        v = v[parts[i]]
    end
    return unwrap(v)
end

-- Returns a function `(args) -> string` for one `{expr}`. A plain dotted path reads through `read_path`; anything
-- else is compiled once, here, so rendering never calls `load`.
local function compile_expression(expr, positional)
    local index = expr == "" and "auto" or expr:match("^%d+$") and tonumber(expr)
    if index then
        if index == "auto" then
            if positional.explicit then error("format: '{}' cannot be mixed with '{N}'", 0) end
            positional.auto = positional.auto + 1
            index = positional.auto
        else
            if index == 0 then error("format: positional placeholders start at {1}", 0) end
            if positional.auto > 0 then error("format: '{N}' cannot be mixed with '{}'", 0) end
            positional.explicit = true
        end
        return function(args) return tostring(unwrap(args[index])) end
    end

    local dotted = expr:match("^%a[%w_.]*$")
    if dotted then
        local parts = {}
        for part in dotted:gmatch("[^%.]+") do parts[#parts + 1] = part end
        return function(args) return tostring(read_path(args, dotted, parts)) end
    end

    -- `current` is saved and restored around each call: an expression can run another render of this template.
    local current
    local env = setmetatable({}, {__index = function(_, key)
        local v = current[key]
        if ref.isRef(v) then return v:get() end
        return v
    end})
    local chunk = assert(load("return " .. expr, "expr", "t", env))
    return function(args)
        local saved = current
        current = args
        local ok, result = pcall(chunk)
        current = saved
        if not ok then error(result, 0) end
        return tostring(result)
    end
end

-- Splits a template into literal strings and `{expr}` function parts.
local function compile_template(template)
    local parts = {}
    local literal = {}
    local pos, len = 1, #template
    local positional = { auto = 0, explicit = false }

    local function flush()
        if #literal > 0 then
            parts[#parts + 1] = table.concat(literal)
            literal = {}
        end
    end

    while pos <= len do
        local c = template:sub(pos, pos)
        local nxt = template:sub(pos + 1, pos + 1)
        if c == "{" and nxt == "{" then
            literal[#literal + 1] = "{"
            pos = pos + 2
        elseif c == "}" and nxt == "}" then
            literal[#literal + 1] = "}"
            pos = pos + 2
        elseif c == "{" then
            local close = template:find("}", pos + 1, true)
            if not close then
                literal[#literal + 1] = template:sub(pos)
                break
            end
            flush()
            parts[#parts + 1] = compile_expression(template:sub(pos + 1, close - 1), positional)
            pos = close + 1
        else
            local stop = template:find("[{}]", pos + 1) or len + 1
            literal[#literal + 1] = template:sub(pos, stop - 1)
            pos = stop
        end
    end
    flush()

    local n = #parts
    return function(args)
        args = args or {}
        local out = {}
        for i = 1, n do
            local part = parts[i]
            out[i] = type(part) == "string" and part or part(args)
        end
        return table.concat(out)
    end
end

local format = setmetatable({}, {
    __call = function(_, template)
        if type(template) ~= "string" then error("format: a template string is expected", 2) end
        local fn = cache[template]
        if not fn then
            fn = compile_template(template)
            if cached >= MAX_CACHED then cache, cached = {}, 0 end
            cache[template] = fn
            cached = cached + 1
        end
        return fn
    end
})

---A read-only computed string that re-renders when a Ref read by a placeholder changes.
function format.computed(template, args)
    local render = format(template)
    return ref.computed(function() return render(args) end)
end

---`format.broadcast(template)` returns `fn(args)` that renders and broadcasts to chat.
function format.broadcast(template)
    local render = format(template)
    return function(args)
        mc.broadcast(render(args))
    end
end

return format
