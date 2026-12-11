---@meta

-- Top-level `mc` table. All entry points live here.

---@class mcApi
mc = {}

mc.worlds = {}
---Create a fresh void dimension on the server thread. Temporary, not restored on restart.
---@return World
function mc.worlds.create() end

---@class ItemOpts
---@field count? integer
---@field name? string
---@field lore? string[]
---@field unbreakable? boolean
---@field custom_model_data? integer
---@field data? table  -- custom data, see Item:setData
---@field components? table<string, any>  -- data components by id, see Item:setComponent
---@field item_model? string
---@field tooltip_style? string
---@field rarity? string
---@field item_name? string
---@field glint? boolean
---@field max_stack_size? integer
---@field use_cooldown? {seconds: number, group?: string}
---@field custom_model? {floats?: number[], flags?: boolean[], strings?: string[], colors?: integer[]}

---@class ItemSpec : ItemOpts
---@field id string

-- === Functions =============================================================

---@param text string
---@param overlay? boolean  -- true: send to the action bar instead of chat
function mc.broadcast(text, overlay) end

---@return number  -- Unix seconds
function mc.time() end

---Schedules a one-shot callback after `delay` ticks.
---@param delay integer
---@param callback fun()
---@return integer  -- task id
function mc.schedule(delay, callback) end

---Schedules a repeating callback.
---@param delay integer    -- initial delay
---@param interval integer -- tick interval
---@param callback fun()
---@return integer  -- task id
function mc.scheduleRepeating(delay, interval, callback) end

---@param id integer
---@return boolean  -- true if the task was found and removed
function mc.cancelTask(id) end

---@param name string  -- e.g. "minecraft:overworld", "minecraft:the_nether"
---@return World
function mc.world(name) end

---@param uuid string
---@return Entity|nil
function mc.getEntity(uuid) end

---@param id integer
---@return Region|nil
function mc.getRegion(id) end

---Returns all live holograms across all worlds.
---@return Hologram[]
function mc.holograms() end

---Returns all live virtual displays (`world:display`) across all worlds.
---@return Display[]
function mc.displays() end

---@param uuid string
---@return Hologram|nil
function mc.getHologram(uuid) end

---Loads a structure from the server's `structures/` folder.
---Throws if the structure is not found.
---@param id string
---@return Structure
function mc.loadStructure(id) end

---Loads a structure from a `.nbt` file inside `config/ignis`. Throws if the path is missing or leaves that directory.
---@param path string Path relative to `config/ignis`
---@return Structure
function mc.loadStructureFile(path) end

---Dumps a Lua value to a string. Useful for debugging.
---@param value any
---@param maxDepth? integer
---@return string
function mc.dump(value, maxDepth) end

---Returns the metatable for a wrapper type. Useful for adding custom methods
---to all wrappers of that type.
---@param name '"entity"'|'"player"'|'"world"'|'"structure"'|'"item"'|'"vec"'|'"inventory"'|'"container"'|'"sidebar"'|'"mob"'|'"hologram"'|'"region"'|'"bossbar"'
---@return table
---@overload fun(name: '"entity"'): Entity
---@overload fun(name: '"player"'): Player
---@overload fun(name: '"world"'): World
---@overload fun(name: '"structure"'): Structure
---@overload fun(name: '"item"'): Item
---@overload fun(name: '"vec"'): Vec
---@overload fun(name: '"inventory"'): Inventory
---@overload fun(name: '"container"'): Container
---@overload fun(name: '"sidebar"'): Sidebar
---@overload fun(name: '"mob"'): Mob
---@overload fun(name: '"hologram"'): Hologram
---@overload fun(name: '"region"'): Region
---@overload fun(name: '"bossbar"'): BossBar
function mc.getMetatable(name)
end

---@param type '"item"'|'"inventory"'
---@param value Item|Inventory
---@return string  -- JSON
function mc.serialise(type, value) end

---@param type '"item"'|'"inventory"'
---@param json string
---@return Item|Inventory|nil
function mc.deserialise(type, json) end

---Creates a new inventory. Size must be 9..54 and a multiple of 9.
---@param size integer
---@return Inventory
function mc.createInventory(size) end

---Registers a custom mob behaviour handler. See /reference/mob-ai.
---@param id string
---@param fn fun(entity: Mob, ctx: table)
function mc.registerBehaviour(id, fn) end

---@param title string
---@param color? BossBarColor
---@param style? BossBarStyle
---@return BossBar
function mc.createBossBar(title, color, style) end

---Executes a Brigadier command and returns (ok, countOrMessage).
---@param command string
---@param opts? ExecuteOpts
---@return boolean, integer|string
function mc.execute(command, opts) end

---Checks a dialog spec (as for `player:showDialog`) without showing it; raises the game's error if it is rejected.
---@param spec table
function mc.decodeDialog(spec) end

---Checks a text component table (as for `player:sendActionBar`) and returns its plain text; raises the game's error
---if it is rejected.
---@param spec string|TextComponent
---@return string
function mc.decodeText(spec) end

---Reports a warning like the engine does: to the server log and, rate-limited, to operators who have
---`px.ignis.prompt_errors`.
---@param context string  -- what was running, e.g. "core:dialog"
---@param text string
function mc.warn(context, text) end

---Creates an ItemStack. Three forms:
---  createItem("minecraft:stone", 64)
---  createItem("minecraft:diamond_sword", { name = "Excalibur", lore = {...}, unbreakable = true })
---  createItem({ id = "minecraft:diamond_sword", count = 1, name = "Excalibur", custom_model_data = 1 })
---@param idOrSpec string|ItemSpec
---@param countOrOpts? integer|ItemOpts
---@return Item
function mc.createItem(idOrSpec, countOrOpts) end

-- === Event methods =========================================================

-- mc.on / mc.off / mc.emit: see 19-events.lua

-- === Properties ============================================================

---Live, per-tick list of online players.
---@type Player[]
mc.players = nil

---Number of currently connected players.
---@type integer
mc.onlineCount = nil

---Global persistent storage. Auto-saved to JSON.
---@type table<string, any>
mc.data = nil

