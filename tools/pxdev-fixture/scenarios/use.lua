local c = assert(require("ext:pxdev").clients.alice)
-- The fixture teleports the player; aim at the lower (button) row.
local player = assert(c:player())
c:look { yaw = player.yaw, pitch = -3 }
return c:use()
