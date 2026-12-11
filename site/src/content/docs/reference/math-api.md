---
title: Math
description: Quaternions, matrices, easing curves and animation helpers - the quat() constructor and the math table extensions.
---

`quat(x, y, z, w)` builds a quaternion, and the stdlib `math` table carries quaternion, matrix,
vector and easing helpers for animation. Angles are radians unless a name says otherwise.

```lua
local turn = math.quat.axis({0, 1, 0}, math.pi / 2)
local tip = turn * vec(1, 0, 0)   -- (0, 0, -1)
```

## Quaternions

`quat(x, y, z, w)` creates a quaternion value. The constructor does not normalize.
Quaternions also appear as plain `{x=, y=, z=, w=}` tables and `{x, y, z, w}` arrays.
Every function that takes a quaternion accepts both forms and returns a `quat()` value.
In `async.parallel` workers, reach nested helpers through their tables (`math.quat`, `math.ease`):
capturing an individual nested function such as `local axis = math.quat.axis` cannot cross threads.

Properties: `q.x`, `q.y`, `q.z`, `q.w` (read/write numbers). Metatable name: `"quat"`.

| Operation | Meaning |
|---|---|
| `a * b` | Hamilton product; applies `b` first, then `a` |
| `q * v` | `v` rotated by `q` (a `vec` comes back) |
| `-q` | negated components |
| `q1 == q2` | all components equal |
| `tostring(q)` | `"(x,y,z,w)"` |

### `q:length()` / `q:lengthSq()`

Return `sqrt(x²+y²+z²+w²)` and its square.

### `q:normalized()`

Returns the unit quaternion. The zero quaternion returns the identity.

### `q:conjugate()` / `q:inverse()`

Return the conjugate `(-x, -y, -z, w)` and the inverse (conjugate divided by `lengthSq()`).
Inverting the zero quaternion is an error.

### `q:dot(other)`

Returns the 4-component dot product.

### `q:angleTo(other)`

Returns the angle in radians between two orientations, in `[0, pi]`. `q` and `-q` are the same
orientation and measure 0 apart.

### `q:rotate(v)`

Returns `v` rotated by `q`. `q` is normalized first, so a scaled quaternion still rotates by
the same rotation. The zero quaternion rotates nothing.

## `math.quat`

| Function | Returns |
|---|---|
| `math.quat.identity()` | the identity quaternion |
| `math.quat.axis(axis, rad)` | rotation of `rad` about `axis` (any length; zero is an error) |
| `math.quat.euler(yaw, pitch, roll)` | yaw about Y, pitch about X, roll about Z, applied roll first (each arg defaults to 0) |
| `math.quat.mul(a, b)` | `a` after `b` |
| `math.quat.slerp(a, b, t)` | shortest-path interpolation at `t` |
| `math.quat.nlerp(a, b, t)` | normalized lerp at `t`; cheaper, uneven speed |
| `math.quat.fromTo(a, b)` | shortest rotation taking direction `a` onto `b` (both non-zero) |
| `math.quat.lookAt(dir, up?)` | rotation whose `-Z` faces `dir`, with `up` (default `{0, 1, 0}`) as the up reference |
| `math.quat.axisAngle(q)` | `axis, rad` (a vec and a number, angle in `[0, pi]`) |
| `math.quat.toEuler(q)` | `yaw, pitch, roll`, the inverse of `math.quat.euler` |
| `math.quat.bezier(a, b, c, d, t)` | cubic bezier through four orientations |

```lua
local aim = math.quat.lookAt({1, 0, 0})  -- -Z now faces +X
local yaw, pitch, roll = math.quat.toEuler(aim)
```

## `math.mat`

Matrices are the row-major 16-number arrays that display transforms accept
(translation in elements 4, 8, 12).
Matrix composition and display transforms normalize rotation quaternions. A zero quaternion gives the identity rotation.

| Function | Returns |
|---|---|
| `math.mat.identity()` | the identity matrix |
| `math.mat.compose(t, l, s, r)` | translate * left rotation * scale * right rotation; every argument optional |
| `math.mat.mul(a, b)` | `a * b` (applies `b` first) |
| `math.mat.apply(m, v)` | `v` transformed by `m`, as a vec |
| `math.mat.from(tr)` | a transform table `{t, l, s, r}` or matrix as a matrix |

## `math.vec`

The `vec` methods work on `vec` values. `math.vec` takes vecs and plain `{x, y, z}` tables in
any form and returns vecs: `lerp(a, b, t)`, `add(a, b)`, `sub(a, b)`, `scale(a, s)`, `dot(a, b)`,
`cross(a, b)`, `length(a)`, `lengthSq(a)`, `normalized(a)` (zero returns `(0, 0, 0)`),
`distance(a, b)`, `distanceSq(a, b)`, `angleBetween(a, b)` (zero vectors are an error).

```lua
local mid = math.vec.lerp({0, 0, 0}, {2, 4, 6}, 0.5)  -- vec(1, 2, 3)
```

## Scalars and angles

| Function | Meaning |
|---|---|
| `math.lerp(a, b, t)` | `a + (b - a) * t` |
| `math.clamp(x, lo, hi)` | `x` limited to `[lo, hi]` |
| `math.remap(x, fromLo, fromHi, toLo, toHi)` | maps between ranges; does not clamp |
| `math.inverseLerp(a, b, x)` | the `t` in `math.lerp(a, b, t) == x` |
| `math.smoothstep(lo, hi, x)` | 0 below `lo`, 1 above `hi`, smooth between |
| `math.wrapAngle(rad)` | the same angle in `(-pi, pi]` |
| `math.lerpAngle(a, b, t)` | interpolation along the shortest arc from `a` to `b` |
| `math.damp(cur, target, rate, dt)` | frame-rate-independent smoothing (below) |
| `math.bezier3(p0, p1, p2, p3, t)` | cubic bezier point through four vecs |

Empty ranges are errors in `remap`, `inverseLerp` and `smoothstep`.

```lua
local turn = math.lerpAngle(math.pi - 0.1, -math.pi + 0.1, 0.5)  -- pi (the short way round)
```

### `math.damp(cur, target, rate, dt)`

Moves `cur` towards `target` by the fraction `1 - exp(-rate * dt)`, so the result does not
depend on how often you call it. Numbers, vecs and quaternions keep their kind: a quat is
slerped, a vec is lerped. `dt` is in seconds, so one server tick is `0.05`.
Call it once per tick with the current value kept in a variable:

```lua
local shown = 0.0
local targetHealth = 20
-- each tick:
shown = math.damp(shown, targetHealth, 8, 0.05)
```

## Easing

`math.ease` holds named curves `f(t)`. Inputs clamp to `[0, 1]`. The families are `Quad`,
`Cubic`, `Sine`, `Expo`, `Circ`, `Back` and `Bounce`, each as `inX`, `outX` and `inOutX`,
plus `linear` and the `Elastic` set (`inElastic`, `outElastic`, `inOutElastic`) — 25 curves.

```lua
local grown = math.ease.outCubic(0.5)  -- 0.875
```

Timelines accept these names as keyframe `ease` values. The quad curves also answer to the
short names `in`, `out` and `inOut` there.

## Spring

`math.spring(initial?, opts?)` returns a spring you push towards a `target` once per tick.
`opts`: `stiffness` (default 120), `damping` (default critical damping, `2*sqrt(stiffness*mass)`),
`mass` (default 1), `target` (default the initial value). Fields `value`, `velocity`, `target`,
`stiffness`, `damping` and `mass` accept finite numbers. Stiffness and mass must be positive, and damping must be non-negative.

```lua
local s = math.spring(0, {target = 1})
s:update(0.05)          -- one server tick; returns the current value
s:reset(0.2, 1)         -- snap to a value, stop, and retarget
```

### `s:update(dt)`

Advances the spring by `dt` seconds and returns the current value. Over the same elapsed time, the result is the same for any update interval while the target and parameters stay constant.

### `s:reset(value?, target?)`

Sets the value (keeps it when omitted), zeroes the velocity, and sets the target when given.
