-- core:display — conveniences over `world:display` (virtual, packet-only display entities).
--
--   local display = require "core:display"
--   local orb = display.item(world, pos, "minecraft:ender_pearl", { billboard = "center", scale = 0.4, glow = true })
--   orb:animate({ transform = { s = 0.8 } }, 10)
--   orb:life(100)
--
-- Handles returned here wrap the core handle (`h.h`): they forward set/moveTo/attach/detach/show/hide/remove/
-- onClick/onAttack and read `valid`, `pos`, `kind`, `id`, and add animate/spin/flyTo/fade/life. Transform tables are
-- `{t = {x,y,z}, l = quat, s = number | {x,y,z}, r = quat}` (translate, left rotation, scale, right rotation) or a
-- row-major 16-number matrix. Quaternions are `{x = , y = , z = , w = }` (a plain {x, y, z, w} array works as well).
local display = {}

local TAU = 2 * math.pi

-- ── Math ───────────────────────────────────────────────────────────────

local function comp(v, name, i, what)
    local x = v[name]
    if x == nil then x = v[i] end
    if type(x) ~= "number" then error(("display: %s must have numeric %s"):format(what or "vector", name), 3) end
    return x
end

local function vec3(v, what)
    if type(v) == "number" then return { x = v, y = v, z = v } end
    return { x = comp(v, "x", 1, what), y = comp(v, "y", 2, what), z = comp(v, "z", 3, what) }
end

local quat = {}

function quat.identity() return { x = 0, y = 0, z = 0, w = 1 } end

local function qget(q)
    if q == nil then return 0, 0, 0, 1 end
    return comp(q, "x", 1, "quaternion"), comp(q, "y", 2, "quaternion"), comp(q, "z", 3, "quaternion"), comp(q, "w", 4, "quaternion")
end

--- Rotation of `rad` radians about `axis` (any length, normalised here).
function quat.axis(axis, rad)
    local a = vec3(axis, "axis")
    local len = math.sqrt(a.x * a.x + a.y * a.y + a.z * a.z)
    if len == 0 then error("display.quat.axis: axis must not be zero", 2) end
    local s = math.sin(rad / 2) / len
    return { x = a.x * s, y = a.y * s, z = a.z * s, w = math.cos(rad / 2) }
end

--- Hamilton product: `mul(a, b)` applies b first, then a.
function quat.mul(a, b)
    local ax, ay, az, aw = qget(a)
    local bx, by, bz, bw = qget(b)
    return {
        x = aw * bx + ax * bw + ay * bz - az * by,
        y = aw * by - ax * bz + ay * bw + az * bx,
        z = aw * bz + ax * by - ay * bx + az * bw,
        w = aw * bw - ax * bx - ay * by - az * bz,
    }
end

--- Yaw about Y, pitch about X, roll about Z (radians); applied roll first, then pitch, then yaw.
function quat.euler(yaw, pitch, roll)
    local qy = quat.axis({ 0, 1, 0 }, yaw or 0)
    local qx = quat.axis({ 1, 0, 0 }, pitch or 0)
    local qz = quat.axis({ 0, 0, 1 }, roll or 0)
    return quat.mul(qy, quat.mul(qx, qz))
end

function quat.slerp(a, b, t)
    local ax, ay, az, aw = qget(a)
    local bx, by, bz, bw = qget(b)
    local dot = ax * bx + ay * by + az * bz + aw * bw
    if dot < 0 then bx, by, bz, bw, dot = -bx, -by, -bz, -bw, -dot end
    local k0, k1
    if dot > 0.9995 then
        k0, k1 = 1 - t, t
    else
        local theta = math.acos(dot)
        local sin = math.sin(theta)
        k0, k1 = math.sin((1 - t) * theta) / sin, math.sin(t * theta) / sin
    end
    local x, y, z, w = ax * k0 + bx * k1, ay * k0 + by * k1, az * k0 + bz * k1, aw * k0 + bw * k1
    local n = math.sqrt(x * x + y * y + z * z + w * w)
    return { x = x / n, y = y / n, z = z / n, w = w / n }
end

local function quatMatrix(q)
    local x, y, z, w = qget(q)
    local n = x * x + y * y + z * z + w * w
    local s = n > 0 and 2 / n or 0
    local xx, yy, zz = x * x * s, y * y * s, z * z * s
    local xy, xz, yz = x * y * s, x * z * s, y * z * s
    local wx, wy, wz = w * x * s, w * y * s, w * z * s
    return {
        1 - yy - zz, xy - wz, xz + wy,
        xy + wz, 1 - xx - zz, yz - wx,
        xz - wy, yz + wx, 1 - xx - yy,
    }
end

local function mul3(a, b)
    local r = {}
    for i = 0, 2 do
        for j = 0, 2 do
            r[i * 3 + j + 1] = a[i * 3 + 1] * b[j + 1] + a[i * 3 + 2] * b[j + 4] + a[i * 3 + 3] * b[j + 7]
        end
    end
    return r
end

local mat = {}

--- Row-major 4x4 (16 numbers, translation in elements 4, 8, 12): the shape `transform` accepts.
function mat.identity()
    return { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 }
end

--- translate(t) * rotate(l) * scale(s) * rotate(r); every argument is optional.
function mat.compose(t, l, s, r)
    local tv = t and vec3(t, "translation") or { x = 0, y = 0, z = 0 }
    local sv = s and vec3(s, "scale") or { x = 1, y = 1, z = 1 }
    local a = mul3(mul3(quatMatrix(l), { sv.x, 0, 0, 0, sv.y, 0, 0, 0, sv.z }), quatMatrix(r))
    return {
        a[1], a[2], a[3], tv.x,
        a[4], a[5], a[6], tv.y,
        a[7], a[8], a[9], tv.z,
        0, 0, 0, 1,
    }
end

function mat.mul(a, b)
    local r = {}
    for i = 0, 3 do
        for j = 1, 4 do
            r[i * 4 + j] = a[i * 4 + 1] * b[j] + a[i * 4 + 2] * b[4 + j] + a[i * 4 + 3] * b[8 + j] + a[i * 4 + 4] * b[12 + j]
        end
    end
    return r
end

--- Transforms a point.
function mat.apply(m, v)
    local p = vec3(v, "point")
    return {
        x = m[1] * p.x + m[2] * p.y + m[3] * p.z + m[4],
        y = m[5] * p.x + m[6] * p.y + m[7] * p.z + m[8],
        z = m[9] * p.x + m[10] * p.y + m[11] * p.z + m[12],
    }
end

--- A `transform` value (table form or matrix) as a matrix.
function mat.from(tr)
    if tr == nil then return mat.identity() end
    if tr[16] ~= nil then return tr end
    return mat.compose(tr.t, tr.l, tr.s, tr.r)
end

display.quat, display.mat = quat, mat

-- ── Handles ────────────────────────────────────────────────────────────

local function copy(t)
    local r = {}
    for k, v in pairs(t) do r[k] = v end
    return r
end

local function checkNumber(name, v, min)
    if type(v) ~= "number" or v ~= v or math.abs(v)==math.huge or (min and v < min) then
        error(("display.%s: expected a number%s, got %s"):format(name, min and (" >= " .. min) or "", tostring(v)), 3)
    end
end

local D = {}

D.__index = function(self, k)
    local m = D[k]
    if m ~= nil then return m end
    return self.h[k]
end

local function wrap(core)
    return setmetatable({ h = core, _tasks = {} }, D)
end

--- Wraps a core handle (`world:display(...)`) to get the sugar methods.
function display.wrap(core) return wrap(core) end

local function track(self, id)
    self._tasks[id] = true
    return id
end

local function after(self, ticks, fn)
    local id
    id = mc.schedule(ticks, function()
        self._tasks[id] = nil
        if self.h.valid then fn() end
    end)
    return track(self, id)
end

function D:set(props)
    local tr = props.transform
    if tr ~= nil then
        if self._rig then
            local rest = copy(props)
            rest.transform, rest.interp = nil, nil
            if next(rest) ~= nil then
                rest.interp = props.interp
            else
                rest = nil
            end
            self._rig:_setLocal(self._name, tr, props.interp, rest)
            return
        end
        self._tr = tr[16] == nil and tr or false
    end
    self.h:set(props)
end

--- `set` with an interpolation of `ticks` ticks (transform, opacity, background, shadow, ... are interpolated by the client).
function D:animate(props, ticks)
    checkNumber("animate ticks", ticks, 0)
    local p = copy(props)
    p.interp = ticks
    self:set(p)
end

function D:moveTo(pos, yaw, pitch)
    self.h:moveTo(pos, yaw, pitch)
    if self._rig then self._rig._externalPlacement=true end
end
function D:attach(entity, offset)
    self.h:attach(entity, offset)
    if self._rig then self._rig._externalPlacement=true end
end
function D:detach()
    self.h:detach()
    if self._rig then self._rig._externalPlacement=true end
end
function D:show(player) self.h:show(player) end
function D:hide(player) self.h:hide(player) end
function D:onClick(fn) self.h:onClick(fn) end
function D:onAttack(fn) self.h:onAttack(fn) end
function D:node() return self end

function D:remove()
    for id in pairs(self._tasks) do mc.cancelTask(id) end
    self._tasks = {}
    self.h:remove()
end

--- Endless rotation about `axis`, one full turn per `period` ticks, in steps shorter than 180 degrees (the client
--- interpolates between rotations the short way). Rotates the right rotation `r`, i.e. about the model's own axes.
--- opts: step (ticks per update), dir (-1 reverses), phase (start angle, radians).
function D:spin(axis, period, opts)
    opts = opts or {}
    checkNumber("spin period", period, 2)
    if self._tr == false then error("display:spin needs a table transform, not a matrix", 2) end
    self:stopSpin()
    local step = opts.step or math.max(1, math.floor(period / 4))
    if step * 2 >= period then step = math.max(1, math.floor((period - 1) / 2)) end
    local d = TAU * step / period * (opts.dir or 1)
    local angle = opts.phase or 0
    local baseR = (self._tr or {}).r
    self._spin = mc.scheduleRepeating(0, step, function()
        if not self.h.valid then return self:stopSpin() end
        angle = angle + d
        local tr = copy(self._tr or {})
        tr.r = quat.mul(quat.axis(axis, angle), baseR)
        self:animate({ transform = tr }, step)
    end)
    track(self, self._spin)
    return self
end

function D:stopSpin()
    if self._spin then
        mc.cancelTask(self._spin)
        self._tasks[self._spin] = nil
        self._spin = nil
    end
end

--- Smooth move to `pos` over `ticks` (max 59, the client's limit).
function D:flyTo(pos, ticks)
    checkNumber("flyTo ticks", ticks, 0)
    self.h:set({ teleport = math.min(ticks, 59) })
    self.h:moveTo(pos)
end

--- Fades out over `ticks`: text goes transparent, other kinds shrink to nothing. `thenRemove` removes it afterwards.
function D:fade(ticks, thenRemove)
    checkNumber("fade ticks", ticks, 0)
    local kind = self.h.kind
    if kind == "text" then
        self:animate({ opacity = 4, background = 0 }, ticks)
    elseif kind ~= "interaction" then
        local tr = copy(self._tr or {})
        tr.s = 0
        self:animate({ transform = tr }, ticks)
    end
    if thenRemove then after(self, ticks, function() self:remove() end) end
end

--- Removes the display after `ticks`.
function D:life(ticks)
    checkNumber("life ticks", ticks, 0)
    after(self, ticks, function() self:remove() end)
    return self
end

-- ── Spawn helpers ──────────────────────────────────────────────────────

local function make(kind, world, pos, props, defaults)
    local p = {}
    if kind ~= "interaction" then
        p.interp, p.teleport, p.brightness = 0, 0, 15
    end
    for k, v in pairs(defaults or {}) do p[k] = v end
    for k, v in pairs(props or {}) do
        if k == "scale" or k == "rotation" or k == "offset" then
            -- folded into `transform` below
        else
            p[k] = v
        end
    end
    props = props or {}
    if p.transform == nil and (props.scale ~= nil or props.rotation ~= nil or props.offset ~= nil) then
        p.transform = { t = props.offset, l = props.rotation, s = props.scale }
    end
    local w = wrap(world:display(kind, pos, p))
    if p.transform ~= nil then w._tr = p.transform[16] == nil and p.transform or false end
    return w
end

--- Item display. `item` is an id or an item table. opts: any `world:display` property plus scale, rotation, offset.
function display.item(world, pos, item, opts)
    return make("item", world, pos, opts, { item = item })
end

function display.block(world, pos, block, opts)
    return make("block", world, pos, opts, { block = block })
end

function display.text(world, pos, text, opts)
    return make("text", world, pos, opts, { text = text, billboard = "center" })
end

-- A text display holding one space draws a rectangle of 5 x 10 font pixels (0.025 blocks each) at scale 1: the
-- background spans x -W/2 .. W/2 + 1 and y 0 .. H + 1 around the entity origin (W = 4 text width, H = 9 text height,
-- 1 pixel of padding on the right and at the top). These scales make it `w` x `h` blocks; the rectangle is not
-- centred on its origin, it begins `QUAD_SKEW * w` further left, so a quad's translation is shifted by that much to
-- make the origin the bottom centre of the visible rectangle.
local QUAD_X, QUAD_Y, QUAD_SKEW = 8.0, 4.0, 0.1
display.QUAD = { x = QUAD_X, y = QUAD_Y, skew = QUAD_SKEW }

-- An object component (`{type = "object", atlas =, sprite =}` or a player head) in a text display is one glyph:
-- advance 8 px (`AtlasGlyphProvider.GLYPH_INFO = GlyphInfo.simple(8.0f)` in the 26.3 client jar) and an 8 x 8 px
-- sprite, 0.025 blocks per pixel at scale 1. The vertical position of the sprite inside the line is not read from the jar.
display.ICON = { w = 8 * 0.025, h = 8 * 0.025 }

local function quadTransform(w, h, t)
    local o = t and vec3(t, "offset") or { x = 0, y = 0, z = 0 }
    o.x = o.x - QUAD_SKEW * w
    return { t = o, s = { x = QUAD_X * w, y = QUAD_Y * h, z = 1 } }
end

--- Coloured rectangle (`argb`) of `w` x `h` blocks.
function display.quad(world, pos, argb, w, h, opts)
    checkNumber("quad w", w, 0)
    checkNumber("quad h", h, 0)
    opts = copy(opts or {})
    if opts.transform == nil and opts.scale == nil then opts.transform = quadTransform(w, h, opts.offset) end
    return make("text", world, pos, opts, { text = " ", background = argb, billboard = "center" })
end

-- ── Groups / rigs ──────────────────────────────────────────────────────

local function finite(n)
    return type(n)=="number" and n==n and math.abs(n)~=math.huge
end
local function transformCopy(tr)
    if tr == nil then return nil end
    if type(tr) ~= "table" then error("display.rig: transform must be a table", 3) end
    local out, raw = {}, false
    for k in pairs(tr) do if type(k) == "number" then raw = true; break end end
    if raw then
        for k in pairs(tr) do
            if type(k) ~= "number" or k % 1 ~= 0 or k < 1 or k > 16 then
                error("display.rig: raw matrices accept exactly sixteen numeric components", 3)
            end
        end
        for i=1,16 do
            if not finite(tr[i]) then error("display.rig: expected sixteen finite matrix components",3) end
            out[i]=tr[i]
        end
        if out[13]~=0 or out[14]~=0 or out[15]~=0 or out[16]~=1 then
            error("display.rig: only affine matrices (last row 0,0,0,1)",3)
        end
    else
        if tr.t~=nil then out.t=vec3(tr.t,"translation") end
        if tr.s~=nil then out.s=vec3(tr.s,"scale") end
        if tr.l~=nil then local x,y,z,w=qget(tr.l);out.l={x=x,y=y,z=z,w=w} end
        if tr.r~=nil then local x,y,z,w=qget(tr.r);out.r={x=x,y=y,z=z,w=w} end
        local m=mat.from(out)
        for i=1,16 do if not finite(m[i]) then error("display.rig: nonfinite transform",3) end end
    end
    return out
end
local function finitePoint(v,name)
    local p=vec3(v,name)
    if not finite(p.x) or not finite(p.y) or not finite(p.z) then
        error("display.rig: nonfinite "..name,3)
    end
    return p
end

local Rig = {}

local IDENTITY = mat.identity()
local NATIVE_FLOAT_MAX = 3.4028234663852886e38
local function checkedMatrix(m, what)
    for i = 1, 16 do
        local value = m[i]
        if not finite(value) or math.abs(value) > NATIVE_FLOAT_MAX then
            error("display.rig: " .. what .. " is outside native float range", 3)
        end
    end
    return m
end

function Rig:_final(name)
    return self._nodes[name].matrix
end

function Rig:node(name)
    local node = self._nodes[name]
    if not node then error("display rig: no node '" .. tostring(name) .. "'", 2) end
    return node.w
end

-- All local and root changes take this path, whether from the display
-- node, a procedural constraint, or a whole keyframe pose. Unchanged
-- matrices are shared with the plan, never updated in place.
local function commitPose(self, transforms, ticks, root, before)
    if ticks ~= nil then checkNumber("pose ticks", ticks, 0) end
    local plan = {}
    for name, tr in pairs(transforms) do
        if not self._nodes[name] then error("display.pose: unknown bone '" .. tostring(name) .. "'", 2) end
        plan[name] = transformCopy(tr)
    end
    local global = {}
    local rigMatrix = root or self._m or IDENTITY
    for _, name in ipairs(self._order) do
        local node = self._nodes[name]
        if root or plan[name] or (node.parent and global[node.parent]) then
            if node.w.h.valid == false then error("display.pose: bone '" .. name .. "' was removed", 2) end
            local parent = node.parent and (global[node.parent] or self._nodes[node.parent].matrix) or rigMatrix
            global[name] = checkedMatrix(mat.mul(parent, mat.from(plan[name] or node.tr)), "composed pose for '" .. name .. "'")
        end
    end
    if before then before() end
    if root then self._m = root end
    for _, name in ipairs(self._order) do
        local node, tr = self._nodes[name], plan[name]
        if tr then node.tr, node.w._tr = tr, tr[16] == nil and tr or false end
        if global[name] then
            node.matrix = global[name]
            node.w.h:set({transform = global[name], interp = ticks})
        end
    end
    return self
end

function Rig:_setLocal(name, tr, interp, rest)
    commitPose(self, {[name] = tr}, interp, nil, rest and function() self._nodes[name].w.h:set(rest) end)
end

--- Sets the parent transform of the whole rig; children follow.
function Rig:transform(t, ticks)
    commitPose(self, {}, ticks, mat.from(transformCopy(t)))
end

--- Commit changed bone transforms as one pose. Check all affected
--- matrices before sending any; submit one matrix per affected display.
function Rig:pose(transforms, ticks)
    return commitPose(self, transforms, ticks)
end

local function affineInverse(m)
    -- Normalize each row first; a uniformly small affine frame may
    -- be perfectly conditioned even though its absolute determinant
    -- is tiny. Inverse columns are unscaled after the cofactor solve.
    local r1=math.max(math.abs(m[1]),math.abs(m[2]),math.abs(m[3]))
    local r2=math.max(math.abs(m[5]),math.abs(m[6]),math.abs(m[7]))
    local r3=math.max(math.abs(m[9]),math.abs(m[10]),math.abs(m[11]))
    if r1==0 or r2==0 or r3==0 then error("display.rig: singular frame",3) end
    local a,b,c=m[1]/r1,m[2]/r1,m[3]/r1
    local d,e,f=m[5]/r2,m[6]/r2,m[7]/r2
    local g,h,i=m[9]/r3,m[10]/r3,m[11]/r3
    local A,B,C=e*i-f*h,c*h-b*i,b*f-c*e
    local D,E,F=f*g-d*i,a*i-c*g,c*d-a*f
    local G,H,I=d*h-e*g,b*g-a*h,a*e-b*d
    local det=a*A+b*D+c*G
    if not finite(det) or math.abs(det)<1e-12 then error("display.rig: singular frame",3) end
    local x,y,z=m[4],m[8],m[12]
    A,B,C=(A/det)/r1,(B/det)/r2,(C/det)/r3
    D,E,F=(D/det)/r1,(E/det)/r2,(F/det)/r3
    G,H,I=(G/det)/r1,(H/det)/r2,(I/det)/r3
    local result={A,B,C,-(A*x+B*y+C*z),D,E,F,-(D*x+E*y+F*z),
        G,H,I,-(G*x+H*y+I*z),0,0,0,1}
    for j=1,16 do if not finite(result[j]) then error("display.rig: nonfinite inverse",3) end end
    return result
end

function Rig:_entityFrame()
    if self._attached or self._externalPlacement then
        error("display.rig: call rig:detach() if attached, then rig:moveTo() to restore shared placement",3)
    end
    for _,name in ipairs(self._order) do
        local h=self._nodes[name].w.h
        if h.valid==false then error("display.rig: bone '"..name.."' was removed",3) end
        local p=h.pos
        if p and (math.abs(p.x-self._pos.x)>1e-6 or math.abs(p.y-self._pos.y)>1e-6 or math.abs(p.z-self._pos.z)>1e-6 or
            (h.yaw and math.abs(h.yaw-self._yaw)>1e-4) or (h.pitch and math.abs(h.pitch-self._pitch)>1e-4)) then
            error("display.rig: bone '"..name.."' was moved outside the rig; restore rig:moveTo()",3)
        end
    end
    -- Actual Minecraft display orientation: negative yaw, positive pitch.
    return mat.compose(self._pos,quat.euler(-math.rad(self._yaw),math.rad(self._pitch),0))
end

function Rig:_frame(name)
    if name~=nil and not self._nodes[name] then error("display.rig: unknown bone '"..name.."'",3) end
    local localM=name and self:_final(name) or self._m or mat.identity()
    return mat.mul(self:_entityFrame(),localM)
end

--- Convert a point to world space; nil bone means the rig frame.
function Rig:toWorld(name,localPoint) return mat.apply(self:_frame(name),finitePoint(localPoint,"local point")) end
--- Convert an absolute world point to the named bone or rig frame.
function Rig:toLocal(name,worldPoint) return mat.apply(affineInverse(self:_frame(name)),finitePoint(worldPoint,"world point")) end

local function minus(a,b) return {x=a.x-b.x,y=a.y-b.y,z=a.z-b.z} end
local function plus(a,b) return {x=a.x+b.x,y=a.y+b.y,z=a.z+b.z} end
local function times(a,s) return {x=a.x*s,y=a.y*s,z=a.z*s} end
local function dot(a,b) return a.x*b.x+a.y*b.y+a.z*b.z end
local function length(a) return math.sqrt(dot(a,a)) end
local function unit(a) return times(a,1/length(a)) end
local function cross(a,b) return {x=a.y*b.z-a.z*b.y,y=a.z*b.x-a.x*b.z,z=a.x*b.y-a.y*b.x} end
local function tangent(a)
    local axis=math.abs(a.x)<.8 and {x=1,y=0,z=0} or {x=0,y=1,z=0}
    return unit(cross(a,axis))
end
local function pointing(a,b)
    a,b=unit(a),unit(b)
    local cos=math.max(-1,math.min(1,dot(a,b)))
    local axis=cross(a,b)
    local sin=length(axis)
    if sin<1e-14 then
        return cos>=0 and quat.identity() or quat.axis(tangent(a),math.pi)
    end
    -- Evaluate the better-conditioned half-angle on each side of 90°.
    -- Near alignment, cos rounds to one before sin loses its signal;
    -- near the antipode, preserve the axis and derive w from sin.
    if cos>=0 then
        local w=math.sqrt((1+cos)*.5)
        local k=.5/w
        return {x=axis.x*k,y=axis.y*k,z=axis.z*k,w=w}
    end
    local v=math.sqrt((1-cos)*.5)
    local k=v/sin
    return {x=axis.x*k,y=axis.y*k,z=axis.z*k,w=.5*sin/v}
end
local function qinv(q) return {x=-q.x,y=-q.y,z=-q.z,w=q.w} end
local function xyz() return {x=0,y=0,z=0} end
local function localTranslation(tr)
    return tr and tr.t and vec3(tr.t,"bone translation") or xyz()
end
local function directBone(node)
    local tr=node.tr
    if tr and (tr[16]~=nil or tr.r~=nil) then error("display.twoBone: chain requires TRS without right rotation", 3) end
    if tr and tr.s~=nil then
        local s=vec3(tr.s,"bone scale")
        if s.x~=1 or s.y~=1 or s.z~=1 then error("display.twoBone: chain bones require unit scale", 3) end
    end
end
--- Pure two-link solver in one coordinate frame. Offsets are authored
--- link vectors (lower and tip child translations); target and pole
--- are both relative to the upper joint. The lower result is relative
--- to upper, with the shaft's minimum rotation measured in the common
--- frame. For procedural limb aim with a virtual tip supply an offset.
function display.solveTwoBone(firstOffset,secondOffset,target,pole)
    local l1,l2=finitePoint(firstOffset,"first offset"),finitePoint(secondOffset,"second offset")
    local v=finitePoint(target,"target")
    local L1,L2=length(l1),length(l2)
    if L1<1e-7 or L2<1e-7 or L1~=L1 or L2~=L2 or L1==math.huge or L2==math.huge then
        error("display.solveTwoBone: both links need finite nonzero length",2)
    end
    local d=length(v)
    if d~=d or d==math.huge then error("display.solveTwoBone: nonfinite target",2) end
    local direction=d>1e-8 and unit(v) or unit(l1)
    local minD=math.max(1e-7,math.abs(L1-L2))
    local reach=math.max(minD,math.min(L1+L2,d))
    local axis=pole and finitePoint(pole,"pole") or tangent(direction)
    local perpendicular=minus(axis,times(direction,dot(axis,direction)))
    if not (length(perpendicular)>1e-7) then perpendicular=tangent(direction) end
    local slide=(L1*L1-L2*L2+reach*reach)/(2*reach)
    local bend=math.sqrt(math.max(0,L1*L1-slide*slide))
    local elbow=plus(times(direction,slide),times(unit(perpendicular),bend))
    local finish=times(direction,reach)
    local upper=pointing(l1,elbow)
    local lower=quat.mul(qinv(upper),pointing(l2,minus(finish,elbow)))
    return {upper=upper,lower=lower,finish=finish,elbow=elbow,clamped=d<minD or d>L1+L2}
end

--- Apply the same solver to a direct upper -> lower -> tip chain.
--- Target and optional pole are absolute world *points*. Tip local
--- orientation is left untouched; a foot-oriented constraint may use
--- the returned pose before committing it with Rig:pose().
function Rig:twoBone(upper,lower,tip,target,opts)
    opts=opts or {}
    local a,b,c=self._nodes[upper],self._nodes[lower],self._nodes[tip]
    if not a or not b or not c or b.parent~=upper or c.parent~=lower then
        error("display.twoBone: expected direct upper -> lower -> tip chain",2)
    end
    directBone(a); directBone(b); directBone(c)
    local frame=self:_frame(a.parent)
    local inverse=affineInverse(frame)
    local origin,l1,l2=localTranslation(a.tr),localTranslation(b.tr),localTranslation(c.tr)
    local result=display.solveTwoBone(l1,l2,minus(mat.apply(inverse,finitePoint(target,"world target")),origin),
        opts.pole and minus(mat.apply(inverse,finitePoint(opts.pole,"world pole")),origin))
    local pose={
        [upper]={t=origin,l=result.upper},
        [lower]={t=l1,l=result.lower},
    }
    if opts.plan~=true then self:pose(pose,opts.interp) end
    return {pose=pose,tip=mat.apply(frame,plus(origin,result.finish)),clamped=result.clamped}
end

--- Rotate the bone's declared local forward axis toward a world point.
--- maxTurn (radians, optional) limits the change relative to current pose.
function Rig:lookAt(name,target,opts)
    opts=opts or {}
    local bone=self._nodes[name]
    if not bone then error("display.lookAt: unknown bone '"..name.."'",2) end
    directBone(bone)
    local inverse=affineInverse(self:_frame(bone.parent))
    local origin=localTranslation(bone.tr)
    local ray=minus(mat.apply(inverse,finitePoint(target,"world target")),origin)
    local forward=finitePoint(opts.axis or {0,0,-1},"forward axis")
    if length(forward)<1e-7 then error("display.lookAt: forward axis cannot be zero",2) end
    if length(ray)<1e-7 then return false end
    local rotation=pointing(forward,ray)
    if opts.maxTurn~=nil then
        checkNumber("lookAt maxTurn",opts.maxTurn,0)
        local ax,ay,az,aw=qget(bone.tr and bone.tr.l)
        local old={x=ax,y=ay,z=az,w=aw}
        local d=math.min(1,math.abs(ax*rotation.x+ay*rotation.y+az*rotation.z+aw*rotation.w))
        local angle=2*math.acos(d)
        if angle>opts.maxTurn then rotation=quat.slerp(old,rotation,opts.maxTurn/angle) end
    end
    local pose={[name]={t=origin,l=rotation}}
    if opts.plan~=true then self:pose(pose,opts.interp) end
    return pose
end

local function each(self, fn)
    for _, name in ipairs(self._order) do fn(self._nodes[name].w) end
end

function Rig:attach(entity, offset) each(self, function(w) w.h:attach(entity, offset) end); self._attached=true end
function Rig:detach()
    each(self, function(w) w.h:detach() end)
    self._attached=false
    local first=self._nodes[self._order[1]].w.h
    self._pos,self._yaw,self._pitch=first.pos,first.yaw,first.pitch
    self._externalPlacement=true
end
function Rig:show(player) each(self, function(w) w:show(player) end) end
function Rig:hide(player) each(self, function(w) w:hide(player) end) end
function Rig:moveTo(pos, yaw, pitch)
    local p=finitePoint(pos,"placement")
    local y,pi=yaw or self._yaw,pitch or self._pitch
    if not finite(y) or not finite(pi) then error("display.rig: nonfinite rig yaw/pitch",2) end
    each(self, function(w) w.h:moveTo(pos, y, pi) end)
    self._pos,self._yaw,self._pitch=p,y,pi
    self._externalPlacement=false
end
function Rig:remove() each(self, function(w) if w.h.valid then w:remove() end end) end

--- Applies the same non-transform properties to every node (`viewers`, `viewRange`, ...).
function Rig:set(props)
    each(self, function(w) w:set(props) end)
end

function Rig:life(ticks)
    checkNumber("life ticks", ticks, 0)
    after(self._nodes[self._order[1]].w, ticks, function() self:remove() end)
    return self
end

Rig.__index = function(self, k)
    local m = Rig[k]
    if m ~= nil then return m end
    if k == "valid" then
        local first = rawget(self, "_nodes")[rawget(self, "_order")[1]]
        return first ~= nil and first.w.h.valid
    end
end

--- spec: name -> { kind = "item"|"block"|"text", parent = name?, transform = ..., <any display property> }.
function display.group(world, pos, spec)
    if type(spec) ~= "table" then error("display.group: spec must be a table",2) end
    local global = {}
    local rig = setmetatable({ _nodes = {}, _order = {}, _roots = {}, _pos=finitePoint(pos,"placement"), _yaw=0, _pitch=0 }, Rig)
    local state = {}

    local function visit(name)
        if state[name] == "done" then return end
        if state[name] == "busy" then error("display.group: parent cycle at '" .. name .. "'", 3) end
        state[name] = "busy"
        local def = spec[name]
        if type(def) ~= "table" then error("display.group: node '"..name.."' must be a table",3) end
        if def.parent ~= nil then
            if type(def.parent) ~= "string" or spec[def.parent] == nil then
                error(("display.group: node '%s' has unknown parent '%s'"):format(name, def.parent), 3)
            end
            visit(def.parent)
        end
        local kind = def.kind
        if kind ~= "item" and kind ~= "block" and kind ~= "text" then
            error(("display.group: node '%s' has kind %s (item, block or text)"):format(name, tostring(kind)), 3)
        end
        local props = copy(def)
        props.kind, props.parent, props.transform = nil, nil, nil
        local tr=transformCopy(def.transform)
        local matrix = mat.from(tr)
        global[name] = checkedMatrix(def.parent and mat.mul(global[def.parent], matrix) or matrix,
            "composed initial transform for '" .. name .. "'")
        rig._nodes[name] = { kind = kind, props = props, parent = def.parent, tr = tr, matrix = global[name], children = {} }
        rig._order[#rig._order + 1] = name
        if def.parent then
            local siblings = rig._nodes[def.parent].children
            siblings[#siblings + 1] = name
        else
            rig._roots[#rig._roots + 1] = name
        end
        state[name] = "done"
    end

    local names = {}
    for name in pairs(spec) do
        if type(name) ~= "string" then error("display.group: node names must be strings",2) end
        names[#names + 1] = name
    end
    table.sort(names)
    for _, name in ipairs(names) do visit(name) end
    -- Native property parsing/factory calls can still fail. Roll back only
    -- handles we actually received; do not retry or overwrite the first error.
    local handles={}
    local ok, err=pcall(function()
        for _,name in ipairs(rig._order) do
            local node=rig._nodes[name]
            local w=make(node.kind,world,pos,node.props)
            handles[#handles+1]=w
            if not w.h or w.h.valid==false then error("display.group: stale native handle for '"..name.."'",0) end
            node.w,node.kind,node.props=w,nil,nil
            w._rig,w._name=rig,name
            local tr=node.tr
            w._tr=tr and tr[16]==nil and tr or false
        end
        for _,name in ipairs(rig._order) do
            local w=rig._nodes[name].w
            if w.h.valid==false then error("display.group: stale native handle for '"..name.."'",0) end
            w.h:set({transform=global[name],interp=0})
        end
    end)
    if not ok then
        for i=#handles,1,-1 do
            pcall(function()
                local w=handles[i]
                if w.h and w.h.valid then w:remove() end
            end)
        end
        error(err,0)
    end
    return rig
end

-- ── Timelines ──────────────────────────────────────────────────────────

local ease = {
    linear = function(x) return x end,
    ["in"] = function(x) return x * x end,
    out = function(x) return 1 - (1 - x) * (1 - x) end,
    inOut = function(x) return x < 0.5 and 2 * x * x or 1 - 2 * (1 - x) * (1 - x) end,
}

local Timeline = {}
Timeline.__index = Timeline

local function lerp(a, b, t) return a + (b - a) * t end

local function lerpVec(a, b, t)
    return { x = lerp(a.x, b.x, t), y = lerp(a.y, b.y, t), z = lerp(a.z, b.z, t) }
end

local function eulerQuat(r)
    local v = vec3(r, "rot")
    return quat.euler(v.y, v.x, v.z)
end

-- channel -> { normalise(value), blend(a, b, t) }
local channels = {
    pos = { norm = function(v) return vec3(v, "pos") end, blend = lerpVec, out = "t" },
    scale = { norm = function(v) return vec3(v, "scale") end, blend = lerpVec, out = "s" },
    rot = { norm = eulerQuat, blend = quat.slerp, out = "l" },
}

--- def: { loop = bool, step = ticks, length = ticks?, tracks = { name = { {t =, pos =, rot =, scale =, ease =}, ... } } }
--- `rot` is {rx, ry, rz} radians. Keyframes fill missing channels by holding the neighbouring value.
function display.timeline(def)
    if type(def) ~= "table" or type(def.tracks) ~= "table" then error("display.timeline: tracks table required", 2) end
    local tl = setmetatable({ loop = def.loop and true or false, step = def.step or 2, tracks = {}, length = def.length or 0 }, Timeline)
    checkNumber("timeline step", tl.step, 1)
    if def.length~=nil then checkNumber("timeline length", def.length, 0) end
    for name, frames in pairs(def.tracks) do
        if #frames == 0 then error("display.timeline: track '" .. name .. "' has no keyframes", 2) end
        local sorted = copy(frames)
        table.sort(sorted, function(a, b) return a.t < b.t end)
        for _, f in ipairs(sorted) do
            checkNumber("timeline keyframe t", f.t, 0)
            if f.ease ~= nil and ease[f.ease] == nil then error("display.timeline: unknown ease '" .. tostring(f.ease) .. "'", 2) end
            for ch, spec in pairs(channels) do
                if f[ch] ~= nil then f["_" .. ch] = spec.norm(f[ch]) end
            end
        end
        tl.tracks[name] = sorted
        if def.length == nil and sorted[#sorted].t > tl.length then tl.length = sorted[#sorted].t end
    end
    return tl
end

local function sampleChannel(frames, ch, time)
    local blend = channels[ch].blend
    local prev, nextF
    for _, f in ipairs(frames) do
        if f["_" .. ch] ~= nil then
            if f.t <= time then prev = f end
            if f.t > time then nextF = f; break end
        end
    end
    if not prev and not nextF then return nil end
    if not prev then return nextF["_" .. ch] end
    if not nextF then return prev["_" .. ch] end
    local x = (time - prev.t) / (nextF.t - prev.t)
    return blend(prev["_" .. ch], nextF["_" .. ch], ease[nextF.ease or "linear"](x))
end

--- Transform table `{t, l, s}` of a track at `time` ticks.
function Timeline:sample(name, time)
    local frames = self.tracks[name]
    if not frames then error("display.timeline: no track '" .. tostring(name) .. "'", 2) end
    local tr = {}
    for ch, spec in pairs(channels) do tr[spec.out] = sampleChannel(frames, ch, time) end
    return tr
end

local Play = {}
Play.__index = Play

function Play:stop()
    if self._task then
        mc.cancelTask(self._task)
        self._task = nil
    end
    self.done = true
end

--- Plays `anim` on a rig (tracks name its nodes) or on a single display (its tracks all drive it).
--- Each step sets the pose one step ahead with an interpolation of `step` ticks.
function display.play(target, anim, opts)
    local step = (opts and opts.step) or anim.step
    checkNumber("play step", step, 1)
    local p = setmetatable({ done = false }, Play)
    local time = 0

    local bind
    if getmetatable(target)==Rig then
        bind={}
        for name in pairs(anim.tracks) do
            local node=target._nodes[name]
            if not node then error("display.play: unknown bone '"..name.."'",2) end
            local tr=node.tr
            if tr and tr[16]~=nil then
                error("display.play: matrix-backed bone '"..name.."' needs a TRS local pose",2)
            end
            bind[name]=tr and copy(tr) or {}
        end
    end
    local function pose(t, interp)
        if bind then
            local result={}
            for name, base in pairs(bind) do
                local tr=copy(base)
                for channel,value in pairs(anim:sample(name,t)) do tr[channel]=value end
                result[name]=tr
            end
            target:pose(result,interp)
        else
            for name in pairs(anim.tracks) do
                target:node(name):set({ transform = anim:sample(name, t), interp = interp })
            end
        end
    end

    pose(0, 0)
    if anim.length <= 0 then
        p.done = true
        return p
    end
    p._task = mc.scheduleRepeating(1, step, function()
        if p.done then return end
        if target.valid == false then return p:stop() end
        time = time + step
        if time >= anim.length and not anim.loop then
            pose(anim.length, step)
            return p:stop()
        end
        pose(anim.loop and time % anim.length or time, step)
    end)
    return p
end

-- ── Bar ────────────────────────────────────────────────────────────────

local Bar = {}

--- Fill level 0..1, animated over `ticks`.
function Bar:set(frac, ticks)
    checkNumber("bar fraction", frac)
    frac = math.max(0, math.min(1, frac))
    local w, h = self._w, self._h
    local width = math.max(w * frac, 1e-4)
    local tr = { t = { x = -w / 2 + width / 2 - QUAD_SKEW * width, y = 0, z = 0.002 }, s = { x = QUAD_X * width, y = QUAD_Y * h, z = 1 } }
    self.frac = frac
    self.rig:node("fg"):animate({ transform = tr }, ticks or 0)
end

Bar.__index = function(self, k)
    local m = Bar[k]
    if m ~= nil then return m end
    local f = self.rig[k]
    if type(f) == "function" then
        return function(_, ...) return f(self.rig, ...) end
    end
    return f
end

--- Horizontal bar of two rectangles. opts: w, h (blocks), fg, bg (ARGB), frac (start level, default 1), plus group
--- properties (viewRange, viewers, ...). The bar billboards; the rig methods (attach, show, remove, ...) work on it.
function display.bar(world, pos, opts)
    opts = copy(opts or {})
    local w, h = opts.w or 1.0, opts.h or 0.1
    local fg, bg = opts.fg or 0xFF33CC33, opts.bg or 0x80000000
    local frac = opts.frac or 1
    opts.w, opts.h, opts.fg, opts.bg, opts.frac = nil, nil, nil, nil, nil
    local function node(color, z)
        local n = copy(opts)
        n.kind, n.text, n.background, n.billboard = "text", " ", color, "center"
        n.transform = { t = { x = -QUAD_SKEW * w, y = 0, z = z }, s = { x = QUAD_X * w, y = QUAD_Y * h, z = 1 } }
        return n
    end
    local rig = display.group(world, pos, { bg = node(bg, 0), fg = node(fg, 0.002) })
    local bar = setmetatable({ rig = rig, _w = w, _h = h, frac = 1 }, Bar)
    if frac ~= 1 then bar:set(frac, 0) end
    return bar
end

return display
