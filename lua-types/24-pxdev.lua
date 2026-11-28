---@meta ext:pxdev

-- PxDev workbench module. Only a managed PxDev environment serves it:
--   local dev = require "ext:pxdev"
-- Client methods capture, inspect and drive a managed Minecraft client through its companion socket.
-- Server handles call a Lua module function on another managed authority. Values cross as plain data; images
-- cross as opaque artifacts.

---An image artifact from a client capture or a remote call. Return it unchanged to include it in the result.
---@class PxdevImage
local PxdevImage = {}

---@class PxdevPose
---@field name string
---@field x number
---@field y number
---@field z number
---@field yaw number
---@field pitch number
---@field dimension string

---@class PxdevCrosshair
---@field type "miss"|"block"|"entity"
---@field hit_x? number
---@field hit_y? number
---@field hit_z? number
---@field x? integer            # block position, block hits only
---@field y? integer
---@field z? integer
---@field block? string          # block id, block hits only
---@field face? "down"|"up"|"north"|"south"|"west"|"east"
---@field entity? string         # entity type id, entity hits only
---@field entity_id? integer

---A clickable menu slot of a container screen.
---@class PxdevSlot
---@field index integer          # 0-based AbstractContainerMenu slot index
---@field item? string           # item registry id; nil for an empty slot
---@field count integer          # 0 for an empty slot
---@field x integer              # top-left of the 16x16 clickable box, in observation image pixels
---@field y integer
---@field width integer          # box size in image pixels
---@field height integer

---@class PxdevScreen
---@field type string
---@field class string           # client screen class name
---@field title string
---@field width integer          # GUI-scaled pixels
---@field height integer
---@field slots? PxdevSlot[]     # container screens only; empty slots included, inactive slots omitted
---@field slot_space? "image_pixels"  # coordinate space of PxdevSlot x/y/width/height

---@class PxdevCameraFrame
---@field at { x: number, y: number, z: number }
---@field look_at { x: number, y: number, z: number }
---@field yaw number
---@field pitch number

---@class PxdevFramebuffer
---@field width integer
---@field height integer

---@class PxdevGui
---@field width integer
---@field height integer
---@field scale number

---A capture-scoped client view. It is bound to the connection, world, player, screen and viewport it was made in;
---screen input rejects it after any of them changes.
---@class PxdevView
---@field client string
---@field observation_id string
---@field image PxdevImage
---@field pose? PxdevPose
---@field crosshair? PxdevCrosshair
---@field screen? PxdevScreen
---@field framebuffer PxdevFramebuffer  # capture pixels; click/text coordinates use them
---@field gui PxdevGui
---@field connected? boolean
---@field endpoint? string        # multiplayer address the client is connected to
---@field camera? PxdevCameraFrame  # set by PxdevCamera:render, nil for :observe

---@class PxdevStatus
---@field client string
---@field target string           # Minecraft target of the client process
---@field ready boolean           # at least one frame has been rendered
---@field state "title"|"connecting"|"disconnected"|"in_world"|"screen"
---@field host? string            # multiplayer endpoint, nil unless in a world on a remote server
---@field port? integer
---@field integrated boolean      # this client hosts the world
---@field player_uuid? string
---@field dimension? string
---@field screen? string          # current screen type while one is open, informational

---@class PxdevControls
---@field look boolean            # in a world
---@field move boolean            # in a world with no screen open
---@field use boolean             # in a world with no screen open
---@field attack boolean          # in a world with no screen open
---@field scroll boolean          # in a world; a screen needs a view and coordinates
---@field click boolean           # in a world with a screen open; needs a GUI observation
---@field text boolean            # in a world with a screen open; needs a GUI observation
---@field key boolean             # in a world with a screen open; needs a GUI observation
---@field command boolean         # in a world

---@class PxdevObservationFeatures
---@field image boolean
---@field pose boolean
---@field crosshair boolean
---@field screen boolean
---@field gui boolean

---What this client can do right now. Capabilities follow its live connection and world state.
---@class PxdevCapabilities
---@field status PxdevStatus
---@field input boolean            # in a world
---@field observe boolean          # in a world and rendered at least one frame
---@field camera boolean           # free-camera capture: in a world, rendered, no screen open
---@field messages boolean
---@field controls PxdevControls
---@field observation PxdevObservationFeatures

---A managed Minecraft client. Methods that talk to the client yield the calling coroutine.
---@class PxdevClient
---@field name string
local PxdevClient = {}

---The client's live status.
---@return PxdevStatus
function PxdevClient:status() end

---What this client can do now.
---@return PxdevCapabilities
function PxdevClient:capabilities() end

---The existing Player wrapper when this client is on the home authority, otherwise nil.
---The match uses the client's player UUID and its managed endpoint (or the integrated instance identity), never its
---username.
---@return Player|nil
function PxdevClient:player() end

---Captures the current frame and capture-scoped state.
---@return PxdevView
function PxdevClient:observe() end

---A free camera for this client. Rendering it does not move the player or change where the player's input aims.
---@return PxdevCamera
function PxdevClient:camera() end

---Sets the absolute view angles, in degrees. The player must be in a world.
---@param options { yaw: number, pitch: number }
function PxdevClient:look(options) end

---Holds a movement key for a number of client ticks.
---@param direction "forward"|"back"|"left"|"right"
---@param ticks integer  -- 0..100
function PxdevClient:move(direction, ticks) end

---One in-world use action.
function PxdevClient:use() end

---One in-world attack action.
function PxdevClient:attack() end

---Scrolls the wheel. On a screen, pass the view and image-pixel coordinates.
---@param steps integer  -- non-zero, -32..32
---@param view? PxdevView
---@param x? integer      -- image pixels from the top-left of `view`
---@param y? integer
function PxdevClient:scroll(steps, view, x, y) end

---Clicks at image pixels from the top-left of a GUI observation. The observation must come from this client.
---@param view PxdevView
---@param x integer
---@param y integer
---@param button? "left"|"right"
function PxdevClient:click(view, x, y, button) end

---Types text into the focused control of a GUI observation.
---@param view PxdevView
---@param text string
function PxdevClient:text(view, text) end

---Sends a named key to a GUI observation: enter, escape, tab, backspace, delete or an arrow key.
---@param view PxdevView
---@param key "enter"|"escape"|"tab"|"backspace"|"delete"|"up"|"down"|"left"|"right"
function PxdevClient:key(view, key) end

---Submits a player command with normal permissions. The leading slash is omitted.
---@param text string
function PxdevClient:command(text) end

---Retained player chat and system messages. The cursor is connection-scoped.
---@param after? string
---@return PxdevMessages
function PxdevClient:messages(after) end

---@class PxdevCamera
---@field client string
local PxdevCamera = {}

---Renders a loaded viewpoint without moving the player. Yields the calling coroutine.
---@param options { at: Vec3Like, look_at: Vec3Like }
---@return PxdevView
function PxdevCamera:render(options) end

---@class PxdevMessage
---@field cursor string
---@field type "chat"|"system"
---@field text string
---@field sender? string
---@field time integer  -- epoch milliseconds

---@class PxdevMessages
---@field messages PxdevMessage[]
---@field next_cursor string
---@field gap boolean

---@class PxdevHomeStatus
---@field instance string
---@field state string
---@field integrated boolean
---@field host? string
---@field port? integer
---@field player_uuid? string
---@field dimension? string
---@field session_token? string

---Another managed authority. Methods that talk to it yield the calling coroutine.
---@class PxdevServer
---@field name string
local PxdevServer = {}

---The authority's live status.
---@return PxdevHomeStatus
function PxdevServer:status() end

---Runs a module function in the other authority's runtime. Arguments and return values are plain data; image
---artifacts are returned as PxdevImage values. Wrappers, functions, refs and Lua source do not cross.
---@param module string   -- module name resolved by the other runtime, e.g. "dev.probes"
---@param fn string
---@param ... any
---@return any            # zero or more return values; further values follow the first
function PxdevServer:call(module, fn, ...) end

---@class PxdevHome
---@field instance string
---@field integrated boolean
---@field state string
---@field host? string
---@field port? integer
---@field call boolean

---Available authorities in this environment. Names map to true; missing clients and the home itself in
---`servers` are absent.
---@class PxdevAuthorities
---@field home PxdevHome
---@field clients table<string, boolean>
---@field servers table<string, boolean>

---@class Pxdev
local dev = {}

---Managed client handles by instance name. Reading a name discovers the live socket; an absent client is nil.
---@type table<string, PxdevClient>
dev.clients = {}

---Other managed authorities by instance name. The current home is not listed.
---@type table<string, PxdevServer>
dev.servers = {}

---Lists available authorities.
---@return PxdevAuthorities
function dev.capabilities() end

return dev
