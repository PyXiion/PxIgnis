---@meta

-- Quaternions and math helpers: the global `quat(x, y, z, w)` constructor, the Quat userdata
-- type, and the PxIgnis additions to the stdlib `math` table (see /reference/math-api).
-- Plain quaternion tables remain valid inputs wherever a Quat is accepted.

---@alias QuatLike {x:number,y:number,z:number,w:number} | {[1]:number,[2]:number,[3]:number,[4]:number}

---@alias MathVecLike Vec|Vec3Like|{[1]:number,[2]:number,[3]:number}

---@class Quat
---@field x number
---@field y number
---@field z number
---@field w number
---@operator mul(Quat|QuatLike): Quat # Applies b first, then a.
---@operator mul(MathVecLike): Vec # Rotates the vector.
---@operator unm: Quat
local Quat = {}
-- `==` compares components; `tostring(q)` renders as `"(x,y,z,w)"`.

---Returns sqrt(x² + y² + z² + w²).
---@return number
function Quat:length() end

---Returns x² + y² + z² + w² (no sqrt).
---@return number
function Quat:lengthSq() end

---Returns the unit quaternion in the same direction. The zero quaternion returns the identity.
---@return Quat
function Quat:normalized() end

---Returns the conjugate (-x, -y, -z, w); the inverse of a unit quaternion.
---@return Quat
function Quat:conjugate() end

---Returns the inverse (conjugate / lengthSq). Errors on the zero quaternion.
---@return Quat
function Quat:inverse() end

---Returns the 4-component dot product.
---@param other Quat|QuatLike
---@return number
function Quat:dot(other) end

---Returns the angle in radians (0..pi) between two orientations; `q` and `-q` are 0 apart.
---@param other Quat|QuatLike
---@return number
function Quat:angleTo(other) end

---Rotates a vector by this quaternion (normalized first; the zero quaternion rotates nothing).
---@param v MathVecLike
---@return Vec
function Quat:rotate(v) end

---Constructs a quaternion from components. The result is not normalized.
---@param x number
---@param y number
---@param z number
---@param w number
---@return Quat
function quat(x, y, z, w) end

---@class SpringOpts
---@field stiffness? number -- spring constant (default 120)
---@field damping? number   -- default: critical damping, 2*sqrt(stiffness*mass)
---@field mass? number      -- default 1
---@field target? number    -- default: the initial value

---@class Spring
---@field value number
---@field velocity number
---@field target number
---@field stiffness number
---@field damping number
---@field mass number
local Spring = {}

---Advances the spring by `dt` seconds and returns the current value.
---@param dt number
---@return number
function Spring:update(dt) end

---Snaps to `value` (keeps the current value when omitted), zeroes velocity, and sets `target` when given.
---@param value? number
---@param target? number
function Spring:reset(value, target) end

---@class QuatLib
---@field identity fun(): Quat
---@field axis fun(axis: MathVecLike, rad: number): Quat
---@field euler fun(yaw?: number, pitch?: number, roll?: number): Quat
---@field mul fun(a: Quat|QuatLike, b: Quat|QuatLike): Quat -- applies b first, then a
---@field slerp fun(a: Quat|QuatLike, b: Quat|QuatLike, t: number): Quat
---@field nlerp fun(a: Quat|QuatLike, b: Quat|QuatLike, t: number): Quat
---@field fromTo fun(a: MathVecLike, b: MathVecLike): Quat
---@field lookAt fun(dir: MathVecLike, up?: MathVecLike): Quat
---@field axisAngle fun(q: Quat|QuatLike): (Vec, number)
---@field toEuler fun(q: Quat|QuatLike): (number, number, number)
---@field bezier fun(a: Quat|QuatLike, b: Quat|QuatLike, c: Quat|QuatLike, d: Quat|QuatLike, t: number): Quat

---@class MatLib
---@field identity fun(): number[]
---@field compose fun(t?: MathVecLike|number, l?: Quat|QuatLike, s?: number|MathVecLike, r?: Quat|QuatLike): number[]
---@field mul fun(a: number[], b: number[]): number[]
---@field apply fun(m: number[], v: MathVecLike): Vec
---@field from fun(tr?: DisplayTransform|number[]): number[]

---@class VecMathLib
---@field lerp fun(a: MathVecLike, b: MathVecLike, t: number): Vec
---@field add fun(a: MathVecLike, b: MathVecLike): Vec
---@field sub fun(a: MathVecLike, b: MathVecLike): Vec
---@field scale fun(a: MathVecLike, s: number): Vec
---@field dot fun(a: MathVecLike, b: MathVecLike): number
---@field cross fun(a: MathVecLike, b: MathVecLike): Vec
---@field length fun(a: MathVecLike): number
---@field lengthSq fun(a: MathVecLike): number
---@field normalized fun(a: MathVecLike): Vec
---@field distance fun(a: MathVecLike, b: MathVecLike): number
---@field distanceSq fun(a: MathVecLike, b: MathVecLike): number
---@field angleBetween fun(a: MathVecLike, b: MathVecLike): number

---@class EaseLib
---@field linear fun(t: number): number
---@field inQuad fun(t: number): number
---@field outQuad fun(t: number): number
---@field inOutQuad fun(t: number): number
---@field inCubic fun(t: number): number
---@field outCubic fun(t: number): number
---@field inOutCubic fun(t: number): number
---@field inSine fun(t: number): number
---@field outSine fun(t: number): number
---@field inOutSine fun(t: number): number
---@field inExpo fun(t: number): number
---@field outExpo fun(t: number): number
---@field inOutExpo fun(t: number): number
---@field inCirc fun(t: number): number
---@field outCirc fun(t: number): number
---@field inOutCirc fun(t: number): number
---@field inBack fun(t: number): number
---@field outBack fun(t: number): number
---@field inOutBack fun(t: number): number
---@field inBounce fun(t: number): number
---@field outBounce fun(t: number): number
---@field inOutBounce fun(t: number): number
---@field inElastic fun(t: number): number
---@field outElastic fun(t: number): number
---@field inOutElastic fun(t: number): number

-- PxIgnis additions to the stdlib `math` table. `damp` keeps the input kind: number in, number out;
-- vec in, vec out; quat in, quat out.
---@class mathlib
---@field lerp fun(a: number, b: number, t: number): number
---@field clamp fun(x: number, lo: number, hi: number): number
---@field remap fun(x: number, fromLo: number, fromHi: number, toLo: number, toHi: number): number
---@field inverseLerp fun(a: number, b: number, x: number): number
---@field smoothstep fun(lo: number, hi: number, x: number): number
---@field wrapAngle fun(rad: number): number
---@field lerpAngle fun(a: number, b: number, t: number): number
---@field bezier3 fun(p0: MathVecLike, p1: MathVecLike, p2: MathVecLike, p3: MathVecLike, t: number): Vec
---@field spring fun(initial?: number, opts?: SpringOpts): Spring
---@field quat QuatLib
---@field mat MatLib
---@field vec VecMathLib
---@field ease EaseLib

---Moves the current value toward the target by the same fraction over equal elapsed time.
---@overload fun(cur: MathVecLike, target: MathVecLike, rate: number, dt: number): Vec
---@overload fun(cur: Quat|QuatLike, target: Quat|QuatLike, rate: number, dt: number): Quat
---@param cur number
---@param target number
---@param rate number
---@param dt number
---@return number
function math.damp(cur, target, rate, dt) end
