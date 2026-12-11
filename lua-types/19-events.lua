---@meta

-- =============================================================================
-- Events: `mc.on(name, function(e) ... end, opts)` and `region:on(...)`.
-- Every built-in event passes one table `e`. Cancellable events are stopped
-- with `e:cancel()`. See /reference/events for details.
-- =============================================================================

---Options for `mc.on` / `region:on`.
---@class EventOptions
---Higher runs first (default 0). Aliases: "lowest" = -200, "low" = -100,
---"normal" = 0, "high" = 100, "highest" = 200.
---@field priority? integer|'"lowest"'|'"low"'|'"normal"'|'"high"'|'"highest"'
---Also call this handler when an earlier handler cancelled the event (default false).
---@field receiveCancelled? boolean
---Minimum number of ticks between two calls of this handler (default 0).
---@field throttle? integer

---@class Event
---@field name string        -- the event name, e.g. "block.break"
---@field cancellable boolean
---@field cancelled boolean  -- set by e:cancel(); a handler with receiveCancelled may set it back to false
---@field reason? string     -- set by e:cancel(reason)
local Event = {}

---Cancels the event. Only cancellable events; only before the handler's first async call.
---@param reason? string  -- for "player.login": the kick message
function Event:cancel(reason) end

---@class PlayerEvent : Event
---@field player Player

---A client that is still in configuration: it has no player yet. Identity comes from the login profile.
---@class Connection
---@field uuid string         -- the login profile UUID
---@field name string         -- the login profile name
---@field locale string       -- client language, e.g. "en_us"
---@field data table<string, any>  -- the UUID's persistent player data (the same table as `player.data` later)
local Connection = {}

---Disconnects this connection. Use inside a dialog button callback to reject the submitted answer.
---@param reason? string
function Connection:kick(reason) end

---@class PlayerConnectEvent : Event
---@field connection Connection

---@class PlayerRespawnEvent : PlayerEvent
---@field alive boolean  -- true when returning from the End, false after death

---@class PlayerChatEvent : PlayerEvent
---@field message string

---@class PlayerMoveEvent : PlayerEvent
---@field from Vec
---@field to Vec

---@class PlayerUseItemEvent : PlayerEvent
---@field hand '"main"'|'"off"'
---@field item Item|nil
---@field itemId string

---@class PlayerAttackEvent : PlayerEvent
---@field target Entity

---@class PlayerInteractEvent : PlayerEvent
---@field target Entity
---@field hand '"main"'|'"off"'

---@class PlayerKillEvent : PlayerEvent
---@field target Entity
---@field source string  -- damage type, e.g. "player"

---@class PlayerCustomClickEvent : PlayerEvent
---@field id string      -- the id of the dialog button's `custom` action, e.g. "pxignis:menu"
---@field payload any    -- the inputs of the dialog as a table (booleans arrive as 0/1), or nil; client data, validate it

---@class PlayerItemEvent : PlayerEvent
---@field item Item

---@class PlayerItemCountEvent : PlayerItemEvent
---@field count integer

---@class PlayerContainerClickEvent : PlayerEvent
---@field slot? integer          -- 1-based menu slot; nil for a click outside the window
---@field clickType string       -- "pickup", "quick_move", "swap", "clone", "throw", "quick_craft", "pickup_all"
---@field slotItem? Item         -- the item in the clicked slot
---@field cursorItem? Item       -- the item on the cursor
---@field inPlayer boolean       -- the clicked slot is one of the player's inventory slots
---@field swapItem? Item         -- on "swap": the player's inventory item exchanged with the slot
---@field playerMenu boolean     -- the open menu is the player's own inventory screen

---@class PlayerSwapHandsEvent : PlayerEvent
---@field main Item|nil  -- the main-hand item before the swap, nil when the hand is empty
---@field off Item|nil   -- the offhand item before the swap, nil when the hand is empty

---@class PlayerHeldSlotEvent : PlayerEvent
---@field from integer  -- the hotbar slot before the change, 0-8
---@field to integer    -- the hotbar slot after the change, 0-8; a step of 1 is a wheel step

---@class BlockUseEvent : BlockEvent
---@field hand '"main"'|'"off"'
---@field item Item?
---@field itemId string

---@class BlockEvent : PlayerEvent
---@field pos Vec
---@field block string  -- block id, e.g. "minecraft:stone"

---@class EntityEvent : Event
---@field entity Entity
---@field player? Player  -- the same object as `entity` when it is a player

---@class EntityDamageEvent : EntityEvent
---@field source string        -- damage type, e.g. "fall", "player_attack"
---@field amount number        -- writable in `entity.hurt` (<= 0 cancels); read-only elsewhere
---@field attacker Entity|nil

---@class EntityDamagedEvent : EntityDamageEvent
---@field blocked boolean      -- blocked by a shield

---@class EntityDropsEvent : EntityEvent
---@field source string        -- damage type of the killing blow
---@field attacker Entity|nil
---@field xp integer           -- XP that will drop; writable (0 = no XP). `e:cancel()` drops no items, equipment or XP
---@field drops Item[]         -- stacks vanilla would drop (loot + mob equipment); remove, replace or append: the final list spawns. Not a player's inventory

---@class RegionEvent : Event
---@field region Region

---@class RegionEntityEvent : RegionEvent
---@field entity Entity
---@field player? Player

---@class RegionMoveEvent : RegionEntityEvent
---@field from Vec
---@field to Vec

---@class RegionDeathEvent : RegionEntityEvent
---@field source string
---@field amount number

---Subscribes a handler to an event. Returns a handler id (pass to `mc.off`).
---Custom events (`mc.emit`) are named `prefix:name`; their handlers get the emitted arguments.
---A name that is neither a built-in event nor `prefix:name` is an error.
---@param event PxIgnisEventName|string
---@param handler fun(...)
---@param opts? EventOptions
---@return integer
---@overload fun(event: '"init"', handler: fun(e: Event), opts?: EventOptions): integer
---@overload fun(event: '"uninit"', handler: fun(e: Event), opts?: EventOptions): integer
---@overload fun(event: '"server_start"', handler: fun(e: Event), opts?: EventOptions): integer
---@overload fun(event: '"server_stop"', handler: fun(e: Event), opts?: EventOptions): integer
---@overload fun(event: '"tick"', handler: fun(e: Event), opts?: EventOptions): integer
---@overload fun(event: '"player.connect"', handler: fun(e: PlayerConnectEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.login"', handler: fun(e: PlayerEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.join"', handler: fun(e: PlayerEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.leave"', handler: fun(e: PlayerEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.respawn"', handler: fun(e: PlayerRespawnEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.chat"', handler: fun(e: PlayerChatEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.move"', handler: fun(e: PlayerMoveEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.use_item"', handler: fun(e: PlayerUseItemEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.attack"', handler: fun(e: PlayerAttackEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.interact"', handler: fun(e: PlayerInteractEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.kill"', handler: fun(e: PlayerKillEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.consume"', handler: fun(e: PlayerItemEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.pickup"', handler: fun(e: PlayerItemCountEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.drop"', handler: fun(e: PlayerItemCountEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.swap_hands"', handler: fun(e: PlayerSwapHandsEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.held_slot"', handler: fun(e: PlayerHeldSlotEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.container_click"', handler: fun(e: PlayerContainerClickEvent), opts?: EventOptions): integer
---@overload fun(event: '"player.custom_click"', handler: fun(e: PlayerCustomClickEvent), opts?: EventOptions): integer
---@overload fun(event: '"block.break"', handler: fun(e: BlockEvent), opts?: EventOptions): integer
---@overload fun(event: '"block.use"', handler: fun(e: BlockUseEvent), opts?: EventOptions): integer
---@overload fun(event: '"block.place"', handler: fun(e: BlockEvent), opts?: EventOptions): integer
---@overload fun(event: '"entity.spawn"', handler: fun(e: EntityEvent), opts?: EventOptions): integer
---@overload fun(event: '"entity.despawn"', handler: fun(e: EntityEvent), opts?: EventOptions): integer
---@overload fun(event: '"entity.hurt"', handler: fun(e: EntityDamageEvent), opts?: EventOptions): integer
---@overload fun(event: '"entity.death"', handler: fun(e: EntityDamageEvent), opts?: EventOptions): integer
---@overload fun(event: '"entity.drops"', handler: fun(e: EntityDropsEvent), opts?: EventOptions): integer
---@overload fun(event: '"entity.damaged"', handler: fun(e: EntityDamagedEvent), opts?: EventOptions): integer
function mc.on(event, handler, opts) end

---Removes a handler registered with `mc.on`.
---@param id integer
---@return boolean  -- true if the handler was found and removed
function mc.off(id) end

---Fires a custom event. Handlers run before this returns.
---@param event string  -- namespaced, e.g. "mymod:boss_killed"; a built-in or bare name is an error
---@param ... any       -- passed to the handlers as they are
---@return boolean      -- false if a handler returned false (cancelled)
function mc.emit(event, ...) end
