package ru.pyxiion.ignis.api

import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.ignis.luaFunction
import ru.pyxiion.ignis.luaFunctionNil
import ru.pyxiion.ignis.luaFunctionZero
import ru.pyxiion.ignis.luaVarFunction
import ru.pyxiion.ignis.toLua
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.expm1
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * PxIgnis additions to the stdlib `math` table plus the global `quat()` constructor: scalars and
 * angles, easing curves, frame-rate-independent damping, a cubic bezier for points, a spring, and
 * the `math.quat` / `math.mat` / `math.vec` namespaces. Installed by `installStdlib` on the main
 * state and every parallel worker, so `StdlibRegistry` paths cover `math`, `math.quat`, `math.mat`,
 * `math.vec`, `math.ease` and the `quat` constructor (direct entries only — capturing `math.quat.slerp`
 * itself into a worker does not cross; capture the tables).
 */
internal fun installMathExt(globals: LuaTable) {
    val math = globals.get("math").checktable()

    // -- Scalars and angles -------------------------------------------------------------

    math.rawset("lerp", luaFunction { a, b, t ->
        val x = a.checkdouble(); val y = b.checkdouble()
        (x + (y - x) * t.checkdouble()).toLua()
    })
    math.rawset("clamp", luaFunction { x, lo, hi ->
        x.checkdouble().coerceIn(lo.checkdouble(), hi.checkdouble()).toLua()
    })
    math.rawset("remap", luaVarFunction { args ->
        val fl = args.arg(2).checkdouble(); val fh = args.arg(3).checkdouble()
        if (fh == fl) throw LuaError("math.remap: input range must not be empty")
        val tl = args.arg(4).checkdouble(); val th = args.arg(5).checkdouble()
        (tl + (args.arg(1).checkdouble() - fl) * (th - tl) / (fh - fl)).toLua()
    })
    math.rawset("inverseLerp", luaFunction { a, b, x ->
        val av = a.checkdouble(); val bv = b.checkdouble()
        if (bv == av) throw LuaError("math.inverseLerp: range must not be empty")
        ((x.checkdouble() - av) / (bv - av)).toLua()
    })
    math.rawset("smoothstep", luaFunction { lo, hi, x ->
        val l = lo.checkdouble(); val h = hi.checkdouble()
        if (h == l) throw LuaError("math.smoothstep: edges must differ")
        val t = ((x.checkdouble() - l) / (h - l)).coerceIn(0.0, 1.0)
        (t * t * (3 - 2 * t)).toLua()
    })
    math.rawset("wrapAngle", luaFunction { a ->
        wrapAngle(a.checkdouble()).toLua()
    })
    math.rawset("lerpAngle", luaFunction { a, b, t ->
        val av = a.checkdouble()
        (av + wrapAngle(b.checkdouble() - av) * t.checkdouble()).toLua()
    })

    // -- Damping, bezier, spring ----------------------------------------------------------

    math.rawset("damp", luaVarFunction { args ->
        val cur = args.arg(1); val target = args.arg(2)
        val r = args.arg(3).checkdouble(); val d = args.arg(4).checkdouble()
        if (r < 0 || d < 0 || r.isNaN() || d.isNaN()) throw LuaError("math.damp: rate and dt must be non-negative numbers")
        val f = 1 - exp(-r * d)
        when {
            cur.isQuatForm() -> quatSlerp(cur.toQuat(), target.toQuat(), f)
            cur.isnumber() -> {
                val x = cur.todouble()
                (x + (target.checkdouble() - x) * f).toLua()
            }
            else -> {
                val a = resolveOperand(cur); val b = resolveOperand(target)
                Vector.of(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, a.z + (b.z - a.z) * f)
            }
        }
    })
    math.rawset("bezier3", luaVarFunction { args ->
        val a = resolveOperand(args.arg(1)); val b = resolveOperand(args.arg(2))
        val c = resolveOperand(args.arg(3)); val d = resolveOperand(args.arg(4))
        val x = args.arg(5).checkdouble()
        val u = 1 - x
        Vector.of(
            u * u * u * a.x + 3 * u * u * x * b.x + 3 * u * x * x * c.x + x * x * x * d.x,
            u * u * u * a.y + 3 * u * u * x * b.y + 3 * u * x * x * c.y + x * x * x * d.y,
            u * u * u * a.z + 3 * u * u * x * b.z + 3 * u * x * x * c.z + x * x * x * d.z,
        )
    })
    math.rawset("spring", luaFunction { initial, opts ->
        val start = springNumber("value", initial.optdouble(0.0))
        val o = if (opts.isnil()) null else opts.checktable()
        fun option(name: String, default: Double) = springNumber(name, o?.rawget(name)?.optdouble(default) ?: default)
        val stiffness = option("stiffness", 120.0)
        val mass = option("mass", 1.0)
        val damping = option("damping", 2 * sqrt(stiffness) * sqrt(mass))
        val target = option("target", start)
        Spring(start, 0.0, target, stiffness, damping, mass)
    })

    // -- math.quat ---------------------------------------------------------------------------

    val quatLib = LuaTable()
    quatLib.rawset("identity", luaFunctionZero { Quat.of(0.0, 0.0, 0.0, 1.0) })
    quatLib.rawset("axis", luaFunction { axis, rad ->
        val a = resolveVecStrict(axis, "math.quat.axis")
        val len = sqrt(a.x * a.x + a.y * a.y + a.z * a.z)
        if (len == 0.0) throw LuaError("math.quat.axis: axis must not be zero")
        quatAxis(a.x / len, a.y / len, a.z / len, rad.checkdouble())
    })
    quatLib.rawset("euler", luaFunction { yaw, pitch, roll ->
        fun opt(v: LuaValue) = if (v.isnil()) 0.0 else v.checkdouble()
        quatEuler(opt(yaw), opt(pitch), opt(roll))
    })
    quatLib.rawset("mul", luaFunction { a, b -> quatMul(a.toQuat(), b.toQuat()) })
    quatLib.rawset("slerp", luaFunction { a, b, t -> quatSlerp(a.toQuat(), b.toQuat(), t.checkdouble()) })
    quatLib.rawset("nlerp", luaFunction { a, b, t -> quatNlerp(a.toQuat(), b.toQuat(), t.checkdouble()) })
    quatLib.rawset("fromTo", luaFunction { a, b ->
        val va = resolveVecStrict(a, "math.quat.fromTo"); val vb = resolveVecStrict(b, "math.quat.fromTo")
        if ((va.x * va.x + va.y * va.y + va.z * va.z) == 0.0 || (vb.x * vb.x + vb.y * vb.y + vb.z * vb.z) == 0.0) {
            throw LuaError("math.quat.fromTo: vectors must not be zero")
        }
        quatFromTo(va.x, va.y, va.z, vb.x, vb.y, vb.z)
    })
    quatLib.rawset("lookAt", luaFunction { dir, up ->
        val d = resolveVecStrict(dir, "math.quat.lookAt")
        if ((d.x * d.x + d.y * d.y + d.z * d.z) == 0.0) throw LuaError("math.quat.lookAt: direction must not be zero")
        val u = if (up.isnil()) Vector.of(0.0, 1.0, 0.0) else resolveVecStrict(up, "math.quat.lookAt up")
        quatLookAt(d.x, d.y, d.z, u.x, u.y, u.z)
    })
    quatLib.rawset("axisAngle", luaVarFunction { args ->
        val (axis, angle) = quatAxisAngle(args.arg(1).toQuat())
        LuaValue.varargsOf(arrayOf(axis as LuaValue, angle.toLua()))
    })
    quatLib.rawset("toEuler", luaVarFunction { args ->
        val (yaw, pitch, roll) = quatToEuler(args.arg(1).toQuat())
        LuaValue.varargsOf(arrayOf(yaw.toLua() as LuaValue, pitch.toLua(), roll.toLua()))
    })
    quatLib.rawset("bezier", luaVarFunction { args ->
        val a = args.arg(1).toQuat(); val b = args.arg(2).toQuat(); val c = args.arg(3).toQuat(); val d = args.arg(4).toQuat()
        val t = args.arg(5).checkdouble()
        val ab = quatSlerp(a, b, t); val bc = quatSlerp(b, c, t); val cd = quatSlerp(c, d, t)
        val abc = quatSlerp(ab, bc, t); val bcd = quatSlerp(bc, cd, t)
        quatSlerp(abc, bcd, t)
    })
    math.rawset("quat", quatLib)

    // -- math.mat ------------------------------------------------------------------------------

    val matLib = LuaTable()
    matLib.rawset("identity", luaFunctionZero { matTableOf(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)) })
    matLib.rawset("compose", luaVarFunction { args -> composeMat(args.arg(1), args.arg(2), args.arg(3), args.arg(4)) })
    matLib.rawset("mul", luaFunction { a, b -> mulMat(a.checktable(), b.checktable()) })
    matLib.rawset("apply", luaFunction { m, v ->
        val mt = mat16(m.checktable())
        val p = resolveOperand(v)
        Vector.of(
            mt[0] * p.x + mt[1] * p.y + mt[2] * p.z + mt[3],
            mt[4] * p.x + mt[5] * p.y + mt[6] * p.z + mt[7],
            mt[8] * p.x + mt[9] * p.y + mt[10] * p.z + mt[11],
        )
    })
    matLib.rawset("from", luaFunction { tr ->
        if (tr.isnil()) return@luaFunction matTableOf(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0))
        val t = tr.checktable()
        if (!t.rawget(16).isnil()) return@luaFunction tr
        composeMat(t.rawget("t"), t.rawget("l"), t.rawget("s"), t.rawget("r"))
    })
    math.rawset("mat", matLib)

    // -- math.vec --------------------------------------------------------------------------------

    val vecLib = LuaTable()
    vecLib.rawset("lerp", luaFunction { a, b, t ->
        val va = resolveOperand(a); val vb = resolveOperand(b); val x = t.checkdouble()
        Vector.of(va.x + (vb.x - va.x) * x, va.y + (vb.y - va.y) * x, va.z + (vb.z - va.z) * x)
    })
    vecLib.rawset("add", luaFunction { a, b -> val va = resolveOperand(a); val vb = resolveOperand(b); Vector.of(va.x + vb.x, va.y + vb.y, va.z + vb.z) })
    vecLib.rawset("sub", luaFunction { a, b -> val va = resolveOperand(a); val vb = resolveOperand(b); Vector.of(va.x - vb.x, va.y - vb.y, va.z - vb.z) })
    vecLib.rawset("scale", luaFunction { a, s -> val va = resolveOperand(a); val x = s.checkdouble(); Vector.of(va.x * x, va.y * x, va.z * x) })
    vecLib.rawset("dot", luaFunction { a, b -> val va = resolveOperand(a); val vb = resolveOperand(b); (va.x * vb.x + va.y * vb.y + va.z * vb.z).toLua() })
    vecLib.rawset("cross", luaFunction { a, b ->
        val va = resolveOperand(a); val vb = resolveOperand(b)
        Vector.of(va.y * vb.z - va.z * vb.y, va.z * vb.x - va.x * vb.z, va.x * vb.y - va.y * vb.x)
    })
    vecLib.rawset("length", luaFunction { a -> val va = resolveOperand(a); sqrt(va.x * va.x + va.y * va.y + va.z * va.z).toLua() })
    vecLib.rawset("lengthSq", luaFunction { a -> val va = resolveOperand(a); (va.x * va.x + va.y * va.y + va.z * va.z).toLua() })
    vecLib.rawset("normalized", luaFunction { a ->
        val va = resolveOperand(a)
        val len = sqrt(va.x * va.x + va.y * va.y + va.z * va.z)
        if (len == 0.0) Vector.of(0.0, 0.0, 0.0) else Vector.of(va.x / len, va.y / len, va.z / len)
    })
    vecLib.rawset("distance", luaFunction { a, b ->
        val va = resolveOperand(a); val vb = resolveOperand(b)
        val dx = va.x - vb.x; val dy = va.y - vb.y; val dz = va.z - vb.z
        sqrt(dx * dx + dy * dy + dz * dz).toLua()
    })
    vecLib.rawset("distanceSq", luaFunction { a, b ->
        val va = resolveOperand(a); val vb = resolveOperand(b)
        val dx = va.x - vb.x; val dy = va.y - vb.y; val dz = va.z - vb.z
        (dx * dx + dy * dy + dz * dz).toLua()
    })
    vecLib.rawset("angleBetween", luaFunction { a, b ->
        val va = resolveOperand(a); val vb = resolveOperand(b)
        val la = sqrt(va.x * va.x + va.y * va.y + va.z * va.z); val lb = sqrt(vb.x * vb.x + vb.y * vb.y + vb.z * vb.z)
        if (la == 0.0 || lb == 0.0) throw LuaError("math.vec.angleBetween: a zero vector has no angle")
        kotlin.math.acos(((va.x * vb.x + va.y * vb.y + va.z * vb.z) / (la * lb)).coerceIn(-1.0, 1.0)).toLua()
    })
    math.rawset("vec", vecLib)

    // -- math.ease -----------------------------------------------------------------------------------

    math.rawset("ease", easeTable())

    // -- quat() constructor ----------------------------------------------------------------------------

    val quatConstructor = luaVarFunction { args ->
        require(args.narg() == 4) { "quat(x, y, z, w) require 4 args" }
        Quat.of(args.arg(1).checkdouble(), args.arg(2).checkdouble(), args.arg(3).checkdouble(), args.arg(4).checkdouble())
    }
    globals.set("quat", quatConstructor)
}

internal fun wrapAngle(rad: Double): Double {
    var r = rad % (2 * PI)
    if (r <= -PI) r += 2 * PI
    if (r > PI) r -= 2 * PI
    return r
}

private fun mat16(t: LuaTable): DoubleArray = DoubleArray(16) { t.rawget(it + 1).checkdouble() }

private fun matTableOf(values: DoubleArray): LuaTable {
    val t = LuaTable()
    for (i in values.indices) t.rawset(i + 1, values[i].toLua())
    return t
}

private fun composeMat(t: LuaValue, l: LuaValue, s: LuaValue, r: LuaValue): LuaValue {
    val tv = if (t.isnil()) Vector.of(0.0, 0.0, 0.0) else resolveOperand(t)
    val sv = if (s.isnil()) Vector.of(1.0, 1.0, 1.0) else resolveOperand(s)
    val lq = if (l.isnil()) Quat.of(0.0, 0.0, 0.0, 1.0) else l.toQuat()
    val rq = if (r.isnil()) Quat.of(0.0, 0.0, 0.0, 1.0) else r.toQuat()
    val a = mul3(quatMatrix9(lq), mul3(doubleArrayOf(sv.x, 0.0, 0.0, 0.0, sv.y, 0.0, 0.0, 0.0, sv.z), quatMatrix9(rq)))
    return matTableOf(
        doubleArrayOf(
            a[0], a[1], a[2], tv.x,
            a[3], a[4], a[5], tv.y,
            a[6], a[7], a[8], tv.z,
            0.0, 0.0, 0.0, 1.0,
        )
    )
}

private fun mul3(a: DoubleArray, b: DoubleArray): DoubleArray {
    val r = DoubleArray(9)
    for (i in 0..2) for (j in 0..2) {
        r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[j + 3] + a[i * 3 + 2] * b[j + 6]
    }
    return r
}

private fun mulMat(a: LuaTable, b: LuaTable): LuaValue {
    val ma = mat16(a); val mb = mat16(b)
    val r = DoubleArray(16)
    for (i in 0..3) for (j in 0..3) {
        r[i * 4 + j] = ma[i * 4] * mb[j] + ma[i * 4 + 1] * mb[4 + j] + ma[i * 4 + 2] * mb[8 + j] + ma[i * 4 + 3] * mb[12 + j]
    }
    return matTableOf(r)
}

// -- Easing ----------------------------------------------------------------------------

private fun easeTable(): LuaTable {
    fun fn(f: (Double) -> Double): LuaValue = luaFunction { t -> f(t.checkdouble().coerceIn(0.0, 1.0)).toLua() }
    val back1 = 1.70158
    val back3 = back1 + 1
    val backC2 = back1 * 1.525
    fun outBounce(t: Double): Double {
        val n1 = 7.5625; val d1 = 2.75
        return when {
            t < 1 / d1 -> n1 * t * t
            t < 2 / d1 -> n1 * (t - 1.5 / d1).pow(2) + 0.75
            t < 2.5 / d1 -> n1 * (t - 2.25 / d1).pow(2) + 0.9375
            else -> n1 * (t - 2.625 / d1).pow(2) + 0.984375
        }
    }
    val elasticC4 = (2 * PI) / 3
    val elasticC5 = (2 * PI) / 4.5
    val table = LuaTable()
    fun put(name: String, f: (Double) -> Double) = table.rawset(name, fn(f))
    put("linear") { it }
    put("inQuad") { it * it }
    put("outQuad") { 1 - (1 - it) * (1 - it) }
    put("inOutQuad") { t -> if (t < 0.5) 2 * t * t else 1 - (-2 * t + 2).pow(2) / 2 }
    put("inCubic") { it.pow(3) }
    put("outCubic") { t -> 1 - (1 - t).pow(3) }
    put("inOutCubic") { t -> if (t < 0.5) 4 * t.pow(3) else 1 - (-2 * t + 2).pow(3) / 2 }
    put("inSine") { t -> 1 - cos(PI * t / 2) }
    put("outSine") { t -> sin(PI * t / 2) }
    put("inOutSine") { t -> -(cos(PI * t) - 1) / 2 }
    put("inExpo") { t -> if (t == 0.0) 0.0 else 2.0.pow(10 * t - 10) }
    put("outExpo") { t -> if (t == 1.0) 1.0 else 1 - 2.0.pow(-10 * t) }
    put("inOutExpo") { t ->
        when {
            t == 0.0 -> 0.0
            t == 1.0 -> 1.0
            t < 0.5 -> 2.0.pow(20 * t - 10) / 2
            else -> (2 - 2.0.pow(-20 * t + 10)) / 2
        }
    }
    put("inCirc") { t -> 1 - sqrt(1 - t * t) }
    put("outCirc") { t -> sqrt(1 - (t - 1).pow(2)) }
    put("inOutCirc") { t -> if (t < 0.5) (1 - sqrt(1 - (2 * t).pow(2))) / 2 else (sqrt(1 - (-2 * t + 2).pow(2)) + 1) / 2 }
    put("inBack") { t -> back3 * t.pow(3) - back1 * t * t }
    put("outBack") { t -> 1 + back3 * (t - 1).pow(3) + back1 * (t - 1).pow(2) }
    put("inOutBack") { t ->
        if (t < 0.5) ((2 * t).pow(2) * ((backC2 + 1) * 2 * t - backC2)) / 2
        else ((2 * t - 2).pow(2) * ((backC2 + 1) * (2 * t - 2) + backC2) + 2) / 2
    }
    put("inBounce") { t -> 1 - outBounce(1 - t) }
    put("outBounce") { t -> outBounce(t) }
    put("inOutBounce") { t -> if (t < 0.5) (1 - outBounce(1 - 2 * t)) / 2 else (1 + outBounce(2 * t - 1)) / 2 }
    put("inElastic") { t ->
        when {
            t == 0.0 -> 0.0
            t == 1.0 -> 1.0
            else -> -2.0.pow(10 * t - 10) * sin((10 * t - 10.75) * elasticC4)
        }
    }
    put("outElastic") { t ->
        when {
            t == 0.0 -> 0.0
            t == 1.0 -> 1.0
            else -> 2.0.pow(-10 * t) * sin((10 * t - 0.75) * elasticC4) + 1
        }
    }
    put("inOutElastic") { t ->
        when {
            t == 0.0 -> 0.0
            t == 1.0 -> 1.0
            t < 0.5 -> -(2.0.pow(20 * t - 10) * sin((20 * t - 11.125) * elasticC5)) / 2
            else -> (2.0.pow(-20 * t + 10) * sin((20 * t - 11.125) * elasticC5)) / 2 + 1
        }
    }
    return table
}

// -- Spring ----------------------------------------------------------------------------

private fun springNumber(name: String, value: Double): Double {
    if (!value.isFinite()) throw LuaError("spring: $name must be finite")
    if ((name == "mass" || name == "stiffness") && value <= 0) throw LuaError("spring: $name must be positive")
    if (name == "damping" && value < 0) throw LuaError("spring: damping must be non-negative")
    return value
}

class Spring internal constructor(
    @JvmField var value: Double,
    @JvmField var velocity: Double,
    @JvmField var target: Double,
    @JvmField var stiffness: Double,
    @JvmField var damping: Double,
    @JvmField var mass: Double,
) : ru.pyxiion.luanova.vm2.LuaUserdata(Unit) {

    init {
        m_instance = this
        setmetatable(MetaTableRegistry.SPRING)
    }

    override fun hashCode(): Int = System.identityHashCode(this)

    override fun equals(other: Any?): Boolean = this === other

    override fun tojstring(): String = "spring(value=$value, velocity=$velocity, target=$target)"

    fun step(dt: Double): Double {
        if (!dt.isFinite() || dt < 0) {
            throw LuaError("spring:update: dt must be a finite non-negative number")
        }
        if (dt == 0.0) return value

        // Evolve the damped oscillator with a constant target over dt.
        val offset = value - target
        val omega = sqrt(stiffness) / sqrt(mass)
        val decay = (damping / 2) / mass
        val rate = sqrt(abs(decay - omega)) * sqrt(decay + omega)
        val positionScale: Double
        val velocityScale: Double
        val response: Double
        if (decay > omega && rate > 0) {
            val fast = decay + rate
            // Compute the slow mode without subtracting two nearly equal rates.
            val slow = omega * (omega / fast)
            val slowDecay = exp(-slow * dt)
            response = slowDecay * (-expm1(-2 * rate * dt) / 2 / rate)
            positionScale = slowDecay + slow * response
            velocityScale = exp(-fast * dt) - slow * response
        } else {
            val envelope = exp(-decay * dt)
            val phase = rate * dt
            val cosine = envelope * cos(phase)
            response = if (phase == 0.0) envelope * dt else envelope * (sin(phase) / rate)
            positionScale = cosine + decay * response
            velocityScale = cosine - decay * response
        }
        val nextValue = target + offset * positionScale + velocity * response
        val nextVelocity = velocity * velocityScale - offset * (omega * (omega * response))
        if (!nextValue.isFinite() || !nextVelocity.isFinite()) throw LuaError("spring:update: result is outside the finite number range")
        value = nextValue
        velocity = nextVelocity
        return value
    }
}

internal fun initSpringMeta(meta: LuaTable) {
    val fields = mapOf(
        "value" to Spring::value,
        "velocity" to Spring::velocity,
        "target" to Spring::target,
        "stiffness" to Spring::stiffness,
        "damping" to Spring::damping,
        "mass" to Spring::mass,
    )
    meta.apply {
        set("__index", luaFunction { self, key ->
            val s = self.checkuserdata(Spring::class.java) as Spring
            val name = key.tojstring()
            val field = fields[name]
            if (field != null) return@luaFunction field.get(s).toLua()
            meta.get(key)
        })
        set("__newindex", luaFunctionNil { self, key, value ->
            val s = self.checkuserdata(Spring::class.java) as Spring
            val name = key.tojstring()
            val field = fields[name] ?: throw LuaError("spring has no field '$name'")
            field.set(s, springNumber(name, value.checkdouble()))
        })
        set("__tostring", luaFunction { a ->
            val s = a.checkuserdata(Spring::class.java) as Spring
            LuaValue.valueOf(s.tojstring())
        })
        set("update", luaFunction { self, dt ->
            val s = self.checkuserdata(Spring::class.java) as Spring
            s.step(dt.checkdouble()).toLua()
        })
        set("reset", luaFunction { self, value, target ->
            val s = self.checkuserdata(Spring::class.java) as Spring
            val nextValue = springNumber("value", value.optdouble(s.value))
            val nextTarget = springNumber("target", target.optdouble(s.target))
            s.value = nextValue
            s.velocity = 0.0
            s.target = nextTarget
            LuaValue.NIL
        })
    }
}
