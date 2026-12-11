local c = assert(require("ext:pxdev").clients.alice)
local player = assert(c:player())
c:look { yaw = player.yaw + 180, pitch = -3 }
return c:use()
