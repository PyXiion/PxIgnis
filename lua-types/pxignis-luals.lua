---@meta _
-- LuaLS only. Resolves Ignis module names without renaming the Lua API or loading game code.
local _, workspace, args = ...
local library = (args and args[1]) or "lua-types"
local root = workspace:gsub("/+$", "") .. "/"
local prefix = root .. library .. "/"
local addonFiles = {}
for i = 2, #(args or {}) do
    local id, path = args[i]:match("^([a-z0-9_-]+)=([a-zA-Z0-9_./-]+%.lua)$")
    if id and path:sub(1, 1) ~= "/" and not path:find("..", 1, true) then
        addonFiles[id] = path
    end
end
local core = {
    format = true, simple = true, chestgui = true, items = true, particles = true,
    dialog = true, display = true, ref = true, ui3d = true,
}

function ResolveRequire(_, name)
    local module = name:match("^core:([a-z0-9_]+)$")
    if module and core[module] then
        return { prefix .. "px-module-" .. module .. ".d.lua" }
    end
    if name == "async" then
        return { prefix .. "px-module-async.d.lua" }
    end
    local ext = name:match("^ext:([a-z0-9_-]+)$")
    if ext then
        if addonFiles[ext] then
            return { root .. addonFiles[ext] }
        end
        -- Installed extensions follow EditorSupport's .types/plugins/<id>/ layout.
        if library == ".types" then
            return { prefix .. "plugins/" .. ext .. "/" .. ext .. ".lua" }
        end
    end
    -- Preserve the default resolver for ordinary Lua imports.
    return nil
end
