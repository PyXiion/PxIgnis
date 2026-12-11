---
title: Runtime worlds
---

Create an isolated void dimension for each match. To use runtime worlds, install Fantasy alongside PxIgnis: 0.7.0+1.21.11 or 0.8.4+26.3, matching the server. Existing scripts without runtime worlds do not require Fantasy.

```lua
local arena = mc.worlds.create()
arena:setBlock(vec(0, 64, 0), "minecraft:stone")
player:teleport(0.5, 65, 0.5, arena.id)
-- After the match, move the player to the lobby before closing.
player:teleport(0.5, 80, 0.5, "minecraft:overworld")
assert(arena:close())
```

### mc.worlds.create()

Returns an ordinary `World` with its own generated identifier. Call this on the server thread. Creation includes native level construction and the first tick: prewarm outside the critical join path. At most 32 managed worlds may exist, including those waiting for deletion. An invalid call raises a Lua error.

The arena has a temporary lifetime. The backend may write world data to its temporary dimension directory while it is live, including evicted chunks. Closing requests deletion. The server does not reopen these worlds on restart. A crash may leave scratch files on disk. This implementation does not provide snapshots, idle eviction policy, or a RAM-only guarantee.

### world.id

The fully qualified identifier to pass to `mc.world` and `player:teleport`. `world.name` is only the path.

### world:close()

Returns `true` once cleanup is accepted, also when repeated on the same wrapper. If anyone is still inside, returns `nil, "occupied"` without kicking them. Persistent and vanilla worlds return `nil, "not_managed"`. All previously issued World wrappers for the instance stop working as soon as cleanup is accepted. Native removal runs at a tick boundary. A successful script reload retires managed worlds and waits for their occupants to leave.
