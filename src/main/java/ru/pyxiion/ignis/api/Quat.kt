package ru.pyxiion.ignis.api

import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.ignis.toLua
import ru.pyxiion.ignis.api.Vector.Companion.toVec3d
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Quaternion userdata behind the global `quat(x, y, z, w)`. Plain `{x=, y=, z=, w=}` tables and
 * `{x, y, z, w}` arrays are accepted everywhere a quaternion is (see [toQuat]); the userdata is what
 * factories and methods return, so results carry operators and methods. `Vector` above is the model.
 */
class Quat private constructor(
    @JvmField
    var x: Double,
    @JvmField
    var y: Double,
    @JvmField
    var z: Double,
    @JvmField
    var w: Double,
) : ru.pyxiion.luanova.vm2.LuaUserdata(Unit) {

    init {
        // Same trap as Vector: `LuaUserdata(this)` in the class header would reference the Companion.
        m_instance = this
        setmetatable(MetaTableRegistry.QUAT)
    }

    override fun hashCode(): Int = System.identityHashCode(this)

    override fun equals(other: Any?): Boolean = this === other

    override fun tojstring(): String = "($x,$y,$z,$w)"

    fun lengthSq(): Double = x * x + y * y + z * z + w * w

    fun normalizedQuat(): Quat {
        val lenSq = lengthSq()
        if (lenSq == 0.0) return of(0.0, 0.0, 0.0, 1.0)
        val len = sqrt(lenSq)
        return of(x / len, y / len, z / len, w / len)
    }

    operator fun component1(): Double = x
    operator fun component2(): Double = y
    operator fun component3(): Double = z
    operator fun component4(): Double = w

    companion object {
        val X = valueOf("x")
        val Y = valueOf("y")
        val Z = valueOf("z")
        val W = valueOf("w")

        fun of(x: Double, y: Double, z: Double, w: Double): Quat = Quat(x, y, z, w)
    }
}

/** `Quat`, `{x=, y=, z=, w=}` or `{x, y, z, w}`. */
internal fun LuaValue.toQuat(): Quat {
    if (this is Quat) return this
    if (istable()) {
        val t = checktable()
        val named = !t.rawget("x").isnil()
        fun c(name: String, i: Int) = t.get(if (named) LuaValue.valueOf(name) else LuaValue.valueOf(i)).checkdouble()
        return Quat.of(c("x", 1), c("y", 2), c("z", 3), c("w", 4))
    }
    throw LuaError("$this is not a quaternion. Expected quat(x, y, z, w), {x=x, y=y, z=z, w=w} or {x, y, z, w}.")
}

/** True when the value reads as a quaternion (quat userdata, named table with `w`, or a 4-array). */
internal fun LuaValue.isQuatForm(): Boolean {
    if (this is Quat) return true
    if (!istable()) return false
    val t = checktable()
    if (!t.rawget("w").isnil()) return true
    return !t.rawget(1).isnil() && !t.rawget(4).isnil()
}

internal fun quatTable(x: Double, y: Double, z: Double, w: Double): LuaValue = Quat.of(x, y, z, w)

// -- Quaternion operations on components -------------------------------------------------

internal fun quatMul(a: Quat, b: Quat): Quat = Quat.of(
    a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
    a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
    a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
    a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
)

/** `axis` must already be unit length. */
internal fun quatAxis(ax: Double, ay: Double, az: Double, rad: Double): Quat {
    val s = sin(rad / 2)
    return Quat.of(ax * s, ay * s, az * s, cos(rad / 2))
}

/** Yaw about Y, pitch about X, roll about Z; applied roll first, then pitch, then yaw. */
internal fun quatEuler(yaw: Double, pitch: Double, roll: Double): Quat {
    val qy = quatAxis(0.0, 1.0, 0.0, yaw)
    val qx = quatAxis(1.0, 0.0, 0.0, pitch)
    val qz = quatAxis(0.0, 0.0, 1.0, roll)
    return quatMul(qy, quatMul(qx, qz))
}

internal fun quatSlerp(a: Quat, b: Quat, t: Double): Quat {
    var bx = b.x; var by = b.y; var bz = b.z; var bw = b.w
    var dot = a.x * bx + a.y * by + a.z * bz + a.w * bw
    if (dot < 0) {
        bx = -bx; by = -by; bz = -bz; bw = -bw; dot = -dot
    }
    val k0: Double
    val k1: Double
    if (dot > 0.9995) {
        k0 = 1 - t; k1 = t
    } else {
        val theta = acos(dot.coerceIn(-1.0, 1.0))
        val s = sin(theta)
        k0 = sin((1 - t) * theta) / s
        k1 = sin(t * theta) / s
    }
    val x = a.x * k0 + bx * k1
    val y = a.y * k0 + by * k1
    val z = a.z * k0 + bz * k1
    val w = a.w * k0 + bw * k1
    val lenSq = x * x + y * y + z * z + w * w
    if (lenSq == 0.0) return a.normalizedQuat()
    val len = sqrt(lenSq)
    return Quat.of(x / len, y / len, z / len, w / len)
}

internal fun quatNlerp(a: Quat, b: Quat, t: Double): Quat {
    var bx = b.x; var by = b.y; var bz = b.z; var bw = b.w
    val dot = a.x * bx + a.y * by + a.z * bz + a.w * bw
    if (dot < 0) {
        bx = -bx; by = -by; bz = -bz; bw = -bw
    }
    val x = a.x + (bx - a.x) * t
    val y = a.y + (by - a.y) * t
    val z = a.z + (bz - a.z) * t
    val w = a.w + (bw - a.w) * t
    val lenSq = x * x + y * y + z * z + w * w
    if (lenSq == 0.0) return a.normalizedQuat()
    val len = sqrt(lenSq)
    return Quat.of(x / len, y / len, z / len, w / len)
}

private fun cross3(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double): DoubleArray =
    doubleArrayOf(ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx)

private fun unit3(x: Double, y: Double, z: Double): DoubleArray {
    val len = sqrt(x * x + y * y + z * z)
    return if (len == 0.0) doubleArrayOf(0.0, 0.0, 0.0) else doubleArrayOf(x / len, y / len, z / len)
}

private fun tangent3(ax: Double, ay: Double, az: Double): DoubleArray {
    val t = if (kotlin.math.abs(ax) < 0.8) cross3(ax, ay, az, 1.0, 0.0, 0.0) else cross3(ax, ay, az, 0.0, 1.0, 0.0)
    return unit3(t[0], t[1], t[2])
}

/** Shortest rotation taking direction `a` onto `b`. Both must be non-zero. */
internal fun quatFromTo(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double): Quat {
    val a = unit3(ax, ay, az)
    val b = unit3(bx, by, bz)
    val cos = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0)
    val axis = cross3(a[0], a[1], a[2], b[0], b[1], b[2])
    val sinLen = sqrt(axis[0] * axis[0] + axis[1] * axis[1] + axis[2] * axis[2])
    if (sinLen < 1e-14) {
        if (cos >= 0) return Quat.of(0.0, 0.0, 0.0, 1.0)
        val t = tangent3(a[0], a[1], a[2])
        return quatAxis(t[0], t[1], t[2], Math.PI)
    }
    // Better-conditioned half-angle on each side of 90 degrees: near alignment `sin` loses
    // its signal before `cos` rounds to 1; near the antipode keep the axis, derive `w` from `sin`.
    if (cos >= 0) {
        val w = sqrt((1 + cos) * 0.5)
        val k = 0.5 / w
        return Quat.of(axis[0] * k, axis[1] * k, axis[2] * k, w)
    }
    val v = sqrt((1 - cos) * 0.5)
    val k = v / sinLen
    return Quat.of(axis[0] * k, axis[1] * k, axis[2] * k, 0.5 * sinLen / v)
}

/** Rotation matrix (row-major 3x3) of `q`; works for non-unit `q` (scaled out). */
internal fun quatMatrix9(q: Quat): DoubleArray {
    val n = q.lengthSq()
    val s = if (n > 0) 2.0 / n else 0.0
    val xx = q.x * q.x * s; val yy = q.y * q.y * s; val zz = q.z * q.z * s
    val xy = q.x * q.y * s; val xz = q.x * q.z * s; val yz = q.y * q.z * s
    val wx = q.w * q.x * s; val wy = q.w * q.y * s; val wz = q.w * q.z * s
    return doubleArrayOf(
        1 - yy - zz, xy - wz, xz + wy,
        xy + wz, 1 - xx - zz, yz - wx,
        xz - wy, yz + wx, 1 - xx - yy,
    )
}

private fun quatFromMatrix9(m: DoubleArray): Quat {
    val trace = m[0] + m[4] + m[8]
    val q: Quat
    if (trace > 0) {
        val s = sqrt(trace + 1.0) * 2
        q = Quat.of((m[7] - m[5]) / s, (m[2] - m[6]) / s, (m[3] - m[1]) / s, 0.25 * s)
    } else if (m[0] > m[4] && m[0] > m[8]) {
        val s = sqrt(1.0 + m[0] - m[4] - m[8]) * 2
        q = Quat.of(0.25 * s, (m[1] + m[3]) / s, (m[2] + m[6]) / s, (m[7] - m[5]) / s)
    } else if (m[4] > m[8]) {
        val s = sqrt(1.0 + m[4] - m[0] - m[8]) * 2
        q = Quat.of((m[1] + m[3]) / s, 0.25 * s, (m[5] + m[7]) / s, (m[2] - m[6]) / s)
    } else {
        val s = sqrt(1.0 + m[8] - m[0] - m[4]) * 2
        q = Quat.of((m[2] + m[6]) / s, (m[5] + m[7]) / s, 0.25 * s, (m[3] - m[1]) / s)
    }
    return q.normalizedQuat()
}

/** Orientation whose -Z faces `dir` (Minecraft/display forward), `up` as the up reference. `dir` must be non-zero; a zero or parallel `up` falls back to any tangent. */
internal fun quatLookAt(dx: Double, dy: Double, dz: Double, ux: Double, uy: Double, uz: Double): Quat {
    val zAxis = unit3(-dx, -dy, -dz)
    var up = unit3(ux, uy, uz)
    var xAxis = cross3(up[0], up[1], up[2], zAxis[0], zAxis[1], zAxis[2])
    if (sqrt(xAxis[0] * xAxis[0] + xAxis[1] * xAxis[1] + xAxis[2] * xAxis[2]) < 1e-12) {
        up = tangent3(zAxis[0], zAxis[1], zAxis[2])
        xAxis = cross3(up[0], up[1], up[2], zAxis[0], zAxis[1], zAxis[2])
    }
    xAxis = unit3(xAxis[0], xAxis[1], xAxis[2])
    val yAxis = cross3(zAxis[0], zAxis[1], zAxis[2], xAxis[0], xAxis[1], xAxis[2])
    val m = doubleArrayOf(
        xAxis[0], yAxis[0], zAxis[0],
        xAxis[1], yAxis[1], zAxis[1],
        xAxis[2], yAxis[2], zAxis[2],
    )
    return quatFromMatrix9(m)
}

/** Canonical axis/angle of `q` (shortest form, angle in [0, pi]). */
internal fun quatAxisAngle(q: Quat): Pair<Vector, Double> {
    var n = q.normalizedQuat()
    if (n.w < 0) n = Quat.of(-n.x, -n.y, -n.z, -n.w)
    val angle = 2 * acos(n.w.coerceIn(-1.0, 1.0))
    val s = sqrt(1 - n.w * n.w)
    val axis = if (s < 1e-8) Vector.of(1.0, 0.0, 0.0) else Vector.of(n.x / s, n.y / s, n.z / s)
    return axis to angle
}

/** Inverse of [quatEuler]: yaw, pitch, roll. At pitch +-90 degrees roll is 0 and yaw absorbs it. */
internal fun quatToEuler(q: Quat): Triple<Double, Double, Double> {
    if (q.lengthSq() == 0.0) throw LuaError("math.quat.toEuler: zero quaternion has no euler angles")
    val m = quatMatrix9(q.normalizedQuat())
    val pitch = asin((-m[5]).coerceIn(-1.0, 1.0))
    if (kotlin.math.abs(kotlin.math.cos(pitch)) > 1e-8) {
        return Triple(atan2(m[2], m[8]), pitch, atan2(m[3], m[4]))
    }
    val yaw = if (pitch > 0) atan2(m[1], m[0]) else atan2(-m[1], m[0])
    return Triple(yaw, pitch, 0.0)
}

/** Angle in [0, pi] between orientations `a` and `b` (double cover aware: `q` and `-q` are 0 apart). */
internal fun quatAngleBetween(a: Quat, b: Quat): Double {
    if (a.lengthSq() == 0.0 || b.lengthSq() == 0.0) throw LuaError("quat:angleTo: a zero quaternion has no angle")
    val an = a.normalizedQuat()
    val bn = b.normalizedQuat()
    val dot = kotlin.math.abs(an.x * bn.x + an.y * bn.y + an.z * bn.z + an.w * bn.w).coerceIn(0.0, 1.0)
    return 2 * acos(dot)
}

/** Rotates `v` by `q`; `q` is normalized first (a zero quaternion rotates nothing). */
internal fun quatRotate(q: Quat, v: Vector): Vector {
    if (q.lengthSq() == 0.0) return Vector.of(v.x, v.y, v.z)
    val n = q.normalizedQuat()
    val t = cross3(n.x, n.y, n.z, v.x, v.y, v.z)
    val c = cross3(n.x, n.y, n.z, t[0], t[1], t[2])
    return Vector.of(
        v.x + 2 * n.w * t[0] + 2 * c[0],
        v.y + 2 * n.w * t[1] + 2 * c[1],
        v.z + 2 * n.w * t[2] + 2 * c[2],
    )
}

internal fun initQuatMeta(meta: LuaTable) {
    meta.apply {
        set("__index", ru.pyxiion.ignis.luaFunction { self, key ->
            val s = self.checkuserdata(Quat::class.java) as Quat
            when (key) {
                Quat.X -> s.x.toLua()
                Quat.Y -> s.y.toLua()
                Quat.Z -> s.z.toLua()
                Quat.W -> s.w.toLua()
                else -> meta.get(key)
            }
        })

        set("__newindex", ru.pyxiion.ignis.luaFunctionNil { self, key, value ->
            val s = self.checkuserdata(Quat::class.java) as Quat
            val v = value.checkdouble()
            when (key) {
                Quat.X -> s.x = v
                Quat.Y -> s.y = v
                Quat.Z -> s.z = v
                Quat.W -> s.w = v
                else -> throw LuaError("quat has no field '${key.tojstring()}'")
            }
        })

        set("__mul", ru.pyxiion.ignis.luaFunction { a, b ->
            when {
                a.isQuatForm() && b is Quat -> quatMul(a.toQuat(), b)
                a is Quat && b.isQuatForm() -> quatMul(a, b.toQuat())
                a is Quat -> quatRotate(a, resolveVecStrict(b, "quat * vector"))
                b is Quat -> quatRotate(b, resolveVecStrict(a, "vector * quat"))
                else -> throw LuaError("quat: multiplication needs two quaternions or a quaternion and a vector")
            }
        })
        set("__unm", ru.pyxiion.ignis.luaFunction { a ->
            val s = a.toQuat()
            quatTable(-s.x, -s.y, -s.z, -s.w)
        })
        set("__eq", ru.pyxiion.ignis.luaFunction { a, b ->
            val r = a.isQuatForm() && b.isQuatForm()
            LuaValue.valueOf(r && a.toQuat().let { qa -> b.toQuat().let { qb -> qa.x == qb.x && qa.y == qb.y && qa.z == qb.z && qa.w == qb.w } })
        })
        set("__tostring", ru.pyxiion.ignis.luaFunction { a ->
            val s = a.toQuat()
            LuaValue.valueOf("(${s.x},${s.y},${s.z},${s.w})")
        })

        set("length", ru.pyxiion.ignis.luaFunction { a ->
            val s = a.checkuserdata(Quat::class.java) as Quat
            sqrt(s.lengthSq()).toLua()
        })
        set("lengthSq", ru.pyxiion.ignis.luaFunction { a ->
            val s = a.checkuserdata(Quat::class.java) as Quat
            s.lengthSq().toLua()
        })
        set("normalized", ru.pyxiion.ignis.luaFunction { a ->
            val s = a.checkuserdata(Quat::class.java) as Quat
            s.normalizedQuat()
        })
        set("conjugate", ru.pyxiion.ignis.luaFunction { a ->
            val s = a.checkuserdata(Quat::class.java) as Quat
            quatTable(-s.x, -s.y, -s.z, s.w)
        })
        set("inverse", ru.pyxiion.ignis.luaFunction { a ->
            val s = a.checkuserdata(Quat::class.java) as Quat
            val lenSq = s.lengthSq()
            if (lenSq == 0.0) throw LuaError("quat:inverse: a zero quaternion cannot be inverted")
            quatTable(-s.x / lenSq, -s.y / lenSq, -s.z / lenSq, s.w / lenSq)
        })
        set("dot", ru.pyxiion.ignis.luaFunction { a, b ->
            val sa = a.checkuserdata(Quat::class.java) as Quat
            val sb = b.toQuat()
            (sa.x * sb.x + sa.y * sb.y + sa.z * sb.z + sa.w * sb.w).toLua()
        })
        set("angleTo", ru.pyxiion.ignis.luaFunction { a, b ->
            val sa = a.checkuserdata(Quat::class.java) as Quat
            quatAngleBetween(sa, b.toQuat()).toLua()
        })
        set("rotate", ru.pyxiion.ignis.luaFunction { a, b ->
            val sa = a.checkuserdata(Quat::class.java) as Quat
            quatRotate(sa, resolveVecStrict(b, "quat:rotate"))
        })
    }
}

/** Vec3Like in any form, but not a bare number (which [resolveOperand] would read as a uniform vector). */
internal fun resolveVecStrict(v: LuaValue, what: String): Vector {
    if (v is Vector) return v
    if (v.istable()) {
        val vec = v.toVec3d()
        return Vector.of(vec.x, vec.y, vec.z)
    }
    throw LuaError("$what: expected a vector vec(x, y, z) or {x, y, z}")
}
