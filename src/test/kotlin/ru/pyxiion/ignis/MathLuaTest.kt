package ru.pyxiion.ignis

import org.joml.Vector3f
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import ru.pyxiion.ignis.api.DisplayLib
import ru.pyxiion.ignis.api.MetaTableRegistry
import ru.pyxiion.ignis.api.Vector
import ru.pyxiion.ignis.api.initQuatMeta
import ru.pyxiion.ignis.api.initSpringMeta
import ru.pyxiion.ignis.api.initVecMeta
import ru.pyxiion.ignis.api.installMathExt
import ru.pyxiion.ignis.luaVarFunction
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Global `quat()`, the `math.*` extensions from `installMathExt`, easing, damp, bezier and spring. */
class MathLuaTest {
    private val state: LuaState = JsePlatform.standardState()

    @BeforeTest
    fun setup() {
        initVecMeta(MetaTableRegistry.VEC)
        initQuatMeta(MetaTableRegistry.QUAT)
        initSpringMeta(MetaTableRegistry.SPRING)
        state.globals.set("vec", luaVarFunction { a -> Vector.of(a.arg(1).checkdouble(), a.arg(2).checkdouble(), a.arg(3).checkdouble()) })
        installMathExt(state.globals)
        run(
            """
            function eq(a, b, what) assert(a == b, (what or "") .. ": expected " .. tostring(b) .. ", got " .. tostring(a)) end
            function near(a, b, what) assert(math.abs(a - b) < 1e-6, (what or "") .. ": expected " .. tostring(b) .. ", got " .. tostring(a)) end
            """.trimIndent()
        )
    }

    private fun run(chunk: String): LuaValue = state.load(chunk, "t").call()

    @Test
    fun `quat constructor, operators and methods`() = run(
        """
        eq(quat(0, 0, 0, 1).w, 1)
        near(quat(0, 1, 0, 0):normalized().y, 1)
        local r = math.quat.axis({0, 1, 0}, math.pi / 2)
        -- * rotates a vector, from either side, and :rotate does the same for plain tables
        local v = r * vec(1, 0, 0); near(v.x, 0); near(v.z, -1)
        local v2 = r:rotate({1, 0, 0}); near(v2.x, 0); near(v2.z, -1)
        local v3 = vec(1, 0, 0) * r; near(v3.z, -1)
        eq(type(r * vec(2, 0, 0)), "userdata")
        -- mul(a, b) applies b first: X90 sends +Y to +Z, then Y90 sends +Z to +X
        local a = math.quat.axis({0, 1, 0}, math.pi / 2)
        local b = math.quat.axis({1, 0, 0}, math.pi / 2)
        local qm = (a * b):rotate({0, 1, 0}); near(qm.x, 1); near(qm.y, 0); near(qm.z, 0)
        assert(math.quat.mul(a, b) == a * b)
        -- conjugate / inverse
        local u = math.quat.euler(0.3, -0.4, 0.5)
        local id = u * u:inverse(); near(math.abs(id.w), 1); near(id.x, 0)
        local cj = u:conjugate(); near(cj.x, -u.x); near(cj.w, u.w)
        -- length, dot, negation, equality (plain tables included)
        near(quat(1, 2, 2, 4):length(), 5)
        near(quat(1, 2, 2, 4):lengthSq(), 25)
        near(quat(1, 0, 0, 0):dot(quat(0, 1, 0, 0)), 0)
        assert(-quat(1, 2, 3, 4) == quat(-1, -2, -3, -4))
        assert(quat(1, 2, 3, 4) == quat(1, 2, 3, 4))
        assert(math.quat.mul({x = 1, y = 2, z = 3, w = 4}, {1, 0, 0, 0}) == quat(1, 2, 3, 4) * quat(1, 0, 0, 0))
        assert(quat(1, 2, 3, 4) ~= quat(1, 2, 3, 5))
        assert(not (quat(1, 2, 3, 4) == vec(1, 2, 3)))
        assert(tostring(quat(1.0, 2.0, 3.0, 4.0)) == "(1.0,2.0,3.0,4.0)", tostring(quat(1.0, 2.0, 3.0, 4.0)))
        -- fields are mutable, unknown ones are not; the constructor wants exactly four numbers
        local m = quat(0, 0, 0, 1); m.x = 0.5; near(m.x, 0.5)
        assert(not pcall(function() m.q = 1 end))
        assert(not pcall(function() return quat(1, 2, 3) end))
        assert(not pcall(function() return quat(1, 2, 3, 4) * 2 end))
        -- zero quaternion
        eq(quat(0, 0, 0, 0):normalized().w, 1)
        assert(not pcall(function() return quat(0, 0, 0, 0):inverse() end))
        local zr = quat(0, 0, 0, 0):rotate(vec(1, 2, 3)); near(zr.x, 1); near(zr.y, 2)
        """
    ).let {}

    @Test
    fun `quat factories and conversions`() = run(
        """
        local q = math.quat
        assert(not pcall(q.axis, {0, 0, 0}, 1))
        local r = q.axis({0, 1, 0}, math.pi / 2)
        -- euler yaw matches axis yaw; slerp halfway is 45 degrees; both covers agree (shortest path)
        near(q.euler(math.pi / 2, 0, 0).y, r.y)
        near(q.slerp(q.identity(), r, 0.5).y, math.sin(math.pi / 8))
        near(q.nlerp(q.identity(), r, 0.5).y, math.sin(math.pi / 8))
        local scaledA, scaledB = quat(0, 0, 0, 2), quat(0, 0, 20, 0)
        near(scaledA:angleTo(q.slerp(scaledA, scaledB, 0.25)), math.pi / 4)
        near(scaledA:angleTo(q.slerp(scaledA, scaledB, 0.5)), math.pi / 2)
        near(scaledA:angleTo(q.nlerp(scaledA, scaledB, 0.5)), math.pi / 2)
        near(math.abs(q.slerp(r, quat(-r.x, -r.y, -r.z, -r.w), 0.5).y), math.abs(r.y))
        -- fromTo
        local fv = q.fromTo({1, 0, 0}, {0, 1, 0}):rotate({1, 0, 0}); near(fv.x, 0); near(fv.y, 1)
        near(q.fromTo({2, 0, 0}, {3, 0, 0}).w, 1)
        near(q.fromTo({1, 0, 0}, {-1, 0, 0}):rotate({1, 0, 0}).x, -1)
        assert(not pcall(q.fromTo, {0, 0, 0}, {1, 0, 0}))
        -- lookAt: -Z faces the direction, up stays up; parallel up falls back without NaNs
        near(q.lookAt({0, 0, -1}):rotate({0, 0, -1}).z, -1)
        local lk = q.lookAt({1, 0, 0}, {0, 1, 0})
        near(lk:rotate({0, 0, -1}).x, 1); near(lk:rotate({0, 0, -1}).y, 0)
        near(lk:rotate({0, 1, 0}).y, 1)
        near(q.lookAt({0, 1, 0}, {0, 1, 0}):rotate({0, 0, -1}).y, 1)
        assert(not pcall(q.lookAt, {0, 0, 0}))
        -- angleTo is double-cover aware
        near(r:angleTo(quat(-r.x, -r.y, -r.z, -r.w)), 0)
        near(q.identity():angleTo(r), math.pi / 2)
        -- axisAngle round-trips through axis
        local u = q.euler(0.3, -0.4, 0.5)
        local ax, ang = q.axisAngle(u)
        near(ax:length(), 1)
        near(math.abs(q.axis(ax, ang):dot(u)), 1)
        near(select(2, q.axisAngle(q.identity())), 0)
        -- toEuler round-trips (rotations compared, euler triples may differ at the gimbal poles)
        for _, e in ipairs({{0.3, -0.4, 0.5}, {-1.2, 0.9, 2.0}, {2.8, 0.1, -2.9}, {0.2, math.pi / 2, 0.5}, {0.5, -math.pi / 2, 1.1}}) do
            local orig = q.euler(e[1], e[2], e[3])
            local yaw, pitch, roll = q.toEuler(orig)
            near(math.abs(q.euler(yaw, pitch, roll):dot(orig)), 1, "euler round trip")
            if math.abs(e[2]) == math.pi / 2 then eq(roll, 0) end
        end
        -- quat bezier: endpoints and the symmetric midpoint
        near(q.bezier(q.identity(), q.identity(), r, r, 0.5).y, math.sin(math.pi / 8))
        near(q.bezier(q.identity(), q.identity(), r, r, 0).w, 1)
        near(math.abs(q.bezier(q.identity(), q.identity(), r, r, 1):dot(r)), 1)
        """
    ).let {}

    @Test
    fun `mat compose mul apply from`() = run(
        """
        local m = math.mat
        local r = math.quat.axis({0, 1, 0}, math.pi / 2)
        local p = m.apply(m.compose(nil, r), {1, 0, 0})
        near(p.x, 0); near(p.z, -1)
        near(p:length(), 1)  -- apply returns a vec
        local c = m.compose({1, 2, 3}, nil, {2, 2, 2})
        local w = m.apply(c, vec(1, 1, 1)); near(w.x, 3); near(w.y, 4); near(w.z, 5)
        -- l/r accept quat() values and plain tables alike
        near(m.apply(m.compose(nil, quat(0, r.y, 0, r.w)), {1, 0, 0}).z, -1)
        near(m.apply(m.compose(nil, nil, nil, {x = r.x, y = r.y, z = r.z, w = r.w}), {1, 0, 0}).z, -1)
        -- from: matrix passthrough is identity, table form composes
        eq(m.from(c), c)
        near(m.apply(m.from({t = {1, 0, 0}, l = r}), {0, 0, 0}).x, 1)
        eq(m.identity()[16], 1)
        near(m.apply(m.mul(c, m.identity()), {1, 1, 1}).x, 3)
        """
    ).let {}

    @Test
    fun `scalars and angles`() = run(
        """
        near(math.lerp(2, 4, 0.25), 2.5)
        near(math.clamp(5, 0, 1), 1); near(math.clamp(-5, 0, 1), 0); near(math.clamp(0.5, 0, 1), 0.5)
        near(math.remap(5, 0, 10, 0, 100), 50)
        near(math.remap(15, 0, 10, 0, 100), 150)  -- remap does not clamp
        near(math.inverseLerp(0, 10, 2.5), 0.25)
        near(math.smoothstep(0, 1, 0.5), 0.5)
        near(math.smoothstep(0, 1, -1), 0); near(math.smoothstep(0, 1, 2), 1)
        near(math.smoothstep(10, 20, 15), 0.5)
        assert(not pcall(math.remap, 1, 2, 2, 0, 1))
        assert(not pcall(math.inverseLerp, 1, 1, 1))
        assert(not pcall(math.smoothstep, 1, 1, 1))
        near(math.wrapAngle(3 * math.pi), math.pi)
        near(math.wrapAngle(-math.pi), math.pi)
        near(math.wrapAngle(0.5), 0.5)
        near(math.lerpAngle(0, math.pi / 2, 0.5), math.pi / 4)
        assert(math.abs(math.abs(math.lerpAngle(math.pi - 0.1, -math.pi + 0.1, 0.5)) - math.pi) < 1e-9)
        """
    ).let {}

    @Test
    fun `ease curves hit their endpoints`() = run(
        """
        local n = 0
        for name, f in pairs(math.ease) do
            n = n + 1
            near(f(0), 0, name .. " start")
            near(f(1), 1, name .. " end")
        end
        eq(n, 25)
        near(math.ease.outQuad(0.5), 0.75)
        near(math.ease.inQuad(0.5), 0.25)
        near(math.ease.inOutCubic(0.5), 0.5)
        near(math.ease.outSine(0.5), math.sin(math.pi / 4))
        near(math.ease.linear(0.3), 0.3)
        near(math.ease.outQuad(2), 1)   -- inputs clamp to 0..1
        near(math.ease.outQuad(-1), 0)
        """
    ).let {}

    @Test
    fun `damp moves numbers vecs and quats`() = run(
        """
        near(math.damp(0, 10, 5, 0.1), 10 * (1 - math.exp(-0.5)))
        near(math.damp(3, 10, 5, 0), 3)
        near(math.damp(0, 10, 5, 100), 10)
        assert(not pcall(math.damp, 0, 1, -1, 0.1))
        local v = math.damp({0, 0, 0}, {10, 20, 30}, 5, 0.1)
        near(v.y, 20 * (1 - math.exp(-0.5)))
        near(v.z, 30 * (1 - math.exp(-0.5)))
        local r = math.quat.axis({0, 1, 0}, math.pi / 2)
        local dq = math.damp(math.quat.identity(), r, 5, 0.1)
        assert(dq:angleTo(math.quat.identity()) < math.pi / 2)
        assert(dq:angleTo(r) < math.pi / 2)
        near(math.damp(math.quat.identity(), r, 5, 100):angleTo(r), 0)
        """
    ).let {}

    @Test
    fun `bezier3 and vec helpers`() = run(
        """
        local p = math.bezier3({0, 0, 0}, {0, 10, 0}, {10, 10, 0}, {10, 0, 0}, 0.5)
        near(p.x, 5); near(p.y, 7.5)
        near(math.bezier3({1, 2, 3}, vec(9, 9, 9), {9, 9, 9}, {4, 5, 6}, 0).y, 2)
        near(math.bezier3({1, 2, 3}, {9, 9, 9}, {9, 9, 9}, {4, 5, 6}, 1).x, 4)
        local s = math.vec.add({1, 2, 3}, {4, 5, 6})
        near(s.x, 5); near(s:lengthSq(), 155)
        near(math.vec.sub({1, 2, 3}, {1, 1, 1}).x, 0)
        near(math.vec.scale({1, 2, 3}, 2).z, 6)
        near(math.vec.dot({1, 0, 0}, {0, 1, 0}), 0)
        near(math.vec.cross({1, 0, 0}, {0, 1, 0}).z, 1)
        near(math.vec.length({3, 4, 0}), 5)
        near(math.vec.lengthSq({3, 4, 0}), 25)
        near(math.vec.normalized({0, 0, 0}):length(), 0)
        near(math.vec.normalized({3, 4, 0}):length(), 1)
        near(math.vec.lerp({0, 0, 0}, {2, 4, 6}, 0.5).y, 2)
        near(math.vec.distance({0, 0, 0}, {3, 4, 0}), 5)
        near(math.vec.distanceSq({0, 0, 0}, {3, 4, 0}), 25)
        near(math.vec.angleBetween({1, 0, 0}, {0, 1, 0}), math.pi / 2)
        assert(not pcall(math.vec.angleBetween, {0, 0, 0}, {1, 0, 0}))
        """
    ).let {}

    @Test
    fun `native display rotations agree with math matrices for nonunit quaternions`() {
        val transforms = run("""
            return {
                {l = quat(0, 2e200, 0, 2e200), r = {3, 0, 0, 3}},
                {l = {0, 2, 0, 2}, r = quat(3, 0, 0, 3)},
                {l = quat(0, 0, 0, 0), r = {0, 0, 0, 0}}
            }
        """)
        for (i in 1..3) {
            val transform = transforms.get(i)
            state.globals.set("transform", transform)
            val expected = run("return math.mat.apply(math.mat.from(transform), {1, 2, 3})")
            val actual = DisplayLib.parseTransform(transform).build(null).matrix.transformPosition(Vector3f(1f, 2f, 3f))
            assertEquals(expected.get("x").todouble(), actual.x.toDouble(), 1e-6)
            assertEquals(expected.get("y").todouble(), actual.y.toDouble(), 1e-6)
            assertEquals(expected.get("z").todouble(), actual.z.toDouble(), 1e-6)
        }
    }

    @Test
    fun `spring settles, overshoots when underdamped, resets`() = run(
        """
        local s = math.spring(0, {target = 10})
        near(s.value, 0); near(s.target, 10); near(s.velocity, 0)
        assert(s.stiffness > 0 and s.damping > 0 and s.mass == 1)
        local x = s:update(0.05)
        assert(x > 0 and x < 10, "first step " .. x)
        for _ = 1, 400 do x = s:update(0.05) end
        near(x, 10); near(s.velocity, 0)
        -- underdamped springs overshoot the target
        local u = math.spring(0, {target = 1, stiffness = 120, damping = 2})
        local peak = -math.huge
        for _ = 1, 200 do local v = u:update(0.05); if v > peak then peak = v end end
        assert(peak > 1.05, "underdamped should overshoot, peak=" .. peak)
        -- reset snaps value, zeroes velocity, optionally retargets
        u:reset(5)
        near(u.value, 5); near(u.velocity, 0); near(u.target, 1)
        u:reset(2, 9); near(u.value, 2); near(u.target, 9)
        -- defaults and validation
        local d = math.spring()
        near(d.value, 0); near(d.target, 0)
        assert(u.bogus == nil)
        assert(not pcall(function() u.bogus = 1 end))
        assert(not pcall(math.spring, 0, {stiffness = 0}))
        assert(not pcall(math.spring, 0, {damping = math.huge}))
        assert(not pcall(function() u.mass = 0 end))
        assert(not pcall(function() u.stiffness = -1 end))
        assert(not pcall(function() u.damping = 0/0 end))
        assert(not pcall(function() u:reset(10, math.huge) end))
        near(u.value, 2); near(u.target, 9); near(u.mass, 1)
        assert(not pcall(function() return u:update(-1) end))
        local stiff = math.spring(0, {target = 1, stiffness = 1000000})
        near(stiff:update(0.05), 1)
        near(stiff.velocity, 0)
        for _, damping in ipairs({0, 4, 8, 20}) do
            local opts = {target = 1, stiffness = 16, damping = damping}
            local coarse, fine = math.spring(0, opts), math.spring(0, opts)
            coarse.velocity, fine.velocity = 0.5, 0.5
            coarse:update(1.0)
            for _ = 1, 20 do fine:update(0.05) end
            near(coarse.value, fine.value); near(coarse.velocity, fine.velocity)
        end
        """
    ).let {}
}
