package ru.pyxiion.ignis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.pyxiion.ignis.Platform
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.core.Registry
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import ru.pyxiion.luanova.vm2.*
import ru.pyxiion.luanova.vm2.lib.LuaContinuableFunction
import ru.pyxiion.luanova.vm2.lib.OneArgFunction
import ru.pyxiion.luanova.vm2.lib.ThreeArgFunction
import ru.pyxiion.luanova.vm2.lib.TwoArgFunction
import ru.pyxiion.luanova.vm2.lib.VarArgFunction
import ru.pyxiion.luanova.vm2.lib.ZeroArgFunction
import org.slf4j.Logger
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.runtime.ScriptWatchdog
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/** Op level that has a script permission when no permissions mod decides it (same as `/ignis`). */
const val SCRIPT_PERMISSION_LEVEL = 4

fun SharedSuggestionProvider.checkPermission(permission: String): Boolean =
    Platform.host.checkPermission(this, permission, SCRIPT_PERMISSION_LEVEL)

/** Operator with the admin command permission level. */
fun ServerPlayer.isAdmin(): Boolean = permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_ADMIN)

/** Searches the registry. Not found means [LuaError] */
fun <T : Any> Registry<T>.lookup(what: String, id: String): T {
    val key = Identifier.tryParse(id) ?: throw LuaError("$what '$id' не найден")
    return getOptional(key).orElseThrow { LuaError("$what '$id' не найден") }
}

fun luaTableOf(vararg items: Pair<String, LuaValue>): LuaTable {
    return LuaTable().apply {
        items.forEach { (k, v) ->
            this.set(k, v)
        }
    }
}

/**
 * Everything that leaves Kotlin for Lua is a [LuaError]: `require`/`check`/`error()` failures (IllegalArgument/IllegalState)
 * become a Lua error with just their message instead of an opaque Java exception with a class name.
 */
inline fun <R> luaGuard(f: () -> R): R = try {
    f()
} catch (e: LuaError) {
    throw e
} catch (e: Exception) {
    throw LuaError(e.message ?: e.toString())
}

// Avoid re-encoding the same Java strings for every wrapper construction and access.
private val wrappedTypeKey = LuaValue.valueOf("__pxrp_type")
@PublishedApi internal val wrappedObjectKey = LuaValue.valueOf("__pxrp_object")

/** The one way to build a wrapper table: metatable, type name and the wrapped object. */
fun wrapObject(meta: LuaTable, type: String, obj: Any): LuaTable = LuaTable().also {
    it.setmetatable(meta)
    it.rawset(wrappedTypeKey, LuaValue.valueOf(type))
    it.rawset(wrappedObjectKey, LuaValue.userdataOf(obj))
}

class KotlinZeroArgBridge(private val f: () -> LuaValue) : ZeroArgFunction() {
    override fun call(): LuaValue = luaGuard { f() }
}

class KotlinOneArgBridge(private val f: (LuaValue) -> LuaValue) : OneArgFunction() {
    override fun call(arg1: LuaValue): LuaValue = luaGuard { f(arg1) }
}

class KotlinTwoArgBridge(private val f: (LuaValue, LuaValue) -> LuaValue) : TwoArgFunction() {
    override fun call(arg1: LuaValue, arg2: LuaValue): LuaValue = luaGuard { f(arg1, arg2) }
}

class KotlinThreeArgBridge(private val f: (LuaValue, LuaValue, LuaValue) -> LuaValue) : ThreeArgFunction() {
    override fun call(arg1: LuaValue, arg2: LuaValue, arg3: LuaValue): LuaValue = luaGuard { f(arg1, arg2, arg3) }
}

class KotlinVarArgBridge(private val f: (args: Varargs) -> Varargs) : VarArgFunction() {
    override fun invoke(args: Varargs): Varargs = luaGuard { f(args) }
}

fun luaFunction(f: (LuaValue) -> LuaValue): LuaFunction = KotlinOneArgBridge(f)
fun luaFunction(f: (LuaValue, LuaValue) -> LuaValue): LuaFunction = KotlinTwoArgBridge(f)
fun luaFunction(f: (LuaValue, LuaValue, LuaValue) -> LuaValue): LuaFunction = KotlinThreeArgBridge(f)
fun ((Varargs) -> Varargs).asVarArgFunction() = KotlinVarArgBridge(this)
fun luaVarFunction(f: (args: Varargs) -> Varargs): LuaFunction = KotlinVarArgBridge(f)

fun luaFunctionZero(f: () -> LuaValue) = KotlinZeroArgBridge(f)
inline fun luaFunctionNil(crossinline f: (LuaValue) -> Unit): LuaFunction =
    luaFunction { v: LuaValue ->
        f(v)
        LuaValue.NIL
    }

inline fun luaFunctionNil(crossinline f: (LuaValue, LuaValue) -> Unit): LuaFunction =
    KotlinTwoArgBridge { arg1, arg2 ->
        f(arg1, arg2)
        LuaValue.NIL
    }

inline fun luaFunctionNil(crossinline f: (LuaValue, LuaValue, LuaValue) -> Unit): LuaFunction =
    KotlinThreeArgBridge { arg1, arg2, arg3 ->
        f(arg1, arg2, arg3)
        LuaValue.NIL
    }

inline fun luaVarFunctionNil(crossinline f: (Varargs) -> Unit): LuaFunction =
    KotlinVarArgBridge { args ->
        f(args)
        LuaValue.NIL
    }

fun luaSuspendFunction(scope: CoroutineScope, block: suspend (Varargs) -> Varargs): LuaFunction =
    object : LuaContinuableFunction<CompletableFuture<Varargs>>() {
        override fun invoke(args: Varargs, continuation: CompletableFuture<Varargs>?): Varargs {
            if (continuation != null) {
                if (continuation.isDone) {
                    try {
                        return continuation.get() ?: LuaValue.NIL
                    } catch (e: ExecutionException) {
                        throw LuaError(e.cause ?: e)
                    } catch (e: CancellationException) {
                        throw LuaError("coroutine cancelled")
                    } catch (e: InterruptedException) {
                        throw LuaError("coroutine interrupted")
                    }
                }
                throw YieldContinuationException(this, args, continuation)
            }

            val thread = LuaState.current()?.currentThread
                ?: throw LuaError("must run inside a coroutine")
            if (thread.isMainThread)
                throw LuaError("cannot yield from main thread")
            val handler = thread.resumeHandler
                ?: throw LuaError("no resume handler configured")

            val future = CompletableFuture<Varargs>()
            future.handle { _, _ ->
                handler.resume(thread, LuaValue.NONE)
                null
            }
            scope.launch {
                try {
                    future.complete(block(args))
                } catch (e: Exception) {
                    future.completeExceptionally(e)
                }
            }
            throw YieldContinuationException(this, args, future)
        }
    }

inline fun luaSuspendFunctionNil(scope: CoroutineScope, crossinline block: suspend (Varargs) -> Unit): LuaFunction =
    luaSuspendFunction(scope) { args ->
        block(args)
        LuaValue.NIL
    }

@JvmName("asVarArgFunctionVoid")
fun ((Varargs) -> Unit).asVarArgFunction() = luaVarFunctionNil(this)

inline fun Boolean.toLua(): LuaBoolean = LuaValue.valueOf(this)
inline fun Int.toLua(): LuaNumber = LuaValue.valueOf(this)
inline fun Float.toLua(): LuaNumber = LuaValue.valueOf(this.toDouble())
inline fun Double.toLua(): LuaNumber = LuaValue.valueOf(this)

inline fun String.toLua(): LuaString = LuaValue.valueOf(this)

fun LuaValue?.takeIfValid(): LuaValue? = this?.takeUnless { it.isnil() }

fun LuaValue?.asJString(): String? = this?.takeIf { it.isstring() }?.checkjstring()

fun LuaValue?.asTable(): LuaTable? = this?.takeIf { it.istable() } as LuaTable?
fun LuaValue?.asFunction(): LuaFunction? = this?.takeIf { it.isfunction() } as LuaFunction?

inline fun <reified T> LuaValue?.asObject(): T? = this?.takeIf { it.isuserdata(T::class.java) }?.touserdata() as T?

inline fun <reified T> LuaValue.unwrap(): T =
    checktable().rawget(wrappedObjectKey).checkuserdata() as T

inline fun <reified T> LuaValue.unwrapOrNull(): T? {
    if (!istable()) return null
    val obj = checktable().rawget(wrappedObjectKey)
    return if (obj.isuserdata()) obj.checkuserdata() as? T else null
}

fun LuaValue?.orNil(): LuaValue = this ?: LuaValue.NIL


fun LuaTable.asSequence(): Sequence<Pair<LuaValue, LuaValue>> = sequence {
    var key: LuaValue = LuaValue.NIL
    while (true) {
        val next = this@asSequence.next(key)
        key = next.arg1()
        if (key.isnil()) break
        yield(Pair(key, next.arg(2)))
    }
}

inline fun LuaTable.forEach(action: (k: LuaValue, v: LuaValue) -> Unit) {
    var k = LuaValue.NIL
    while (true) {
        val next = next(k)
        if (next.isnil(1)) break
        k = next.arg(1)
        action(k, next.arg(2))
    }
}

fun Iterable<LuaValue>?.toLuaArray(): LuaTable {
    return LuaTable().apply {
        this@toLuaArray?.forEachIndexed { i, value -> set(i + 1, value) }
    }
}

/** Java value to Lua. Integral Java types stay integers in Lua; a Long outside the int range becomes a double. */
fun toLuaValue(obj: Any?): LuaValue = when (obj) {
    null -> LuaValue.NIL
    is LuaValue -> obj
    is Boolean -> LuaValue.valueOf(obj)
    is Byte, is Short, is Int -> LuaValue.valueOf((obj as Number).toInt())
    is Long -> if (obj in Int.MIN_VALUE..Int.MAX_VALUE) LuaValue.valueOf(obj.toInt()) else LuaValue.valueOf(obj.toDouble())
    is Float, is Double -> LuaValue.valueOf((obj as Number).toDouble())
    is String -> LuaValue.valueOf(obj)
    is Array<*> -> obj.asIterable().map(::toLuaValue).toLuaArray()
    is List<*> -> obj.map(::toLuaValue).toLuaArray()
    is Map<*, *> -> LuaTable().apply { obj.forEach { (k, v) -> set(toLuaValue(k), toLuaValue(v)) } }
    else -> LuaValue.userdataOf(obj)
}

fun Iterable<Pair<LuaValue, LuaValue>>?.toLuaTable(): LuaTable {
    return LuaTable().apply {
        this@toLuaTable?.forEach { (k, v) -> set(k, v) }
    }
}

fun LuaThread.resumeOrThrow(args: Varargs): Varargs {
    val r = ScriptWatchdog.guard { resume(args) }
    if (!r.arg1().toboolean()) throw lastError ?: LuaError(r.arg(2).optjstring("Unknown coroutine error"))
    return r
}

fun LuaThread.resumeOrLog(args: Varargs, context: String): Varargs {
    val r = ScriptWatchdog.guard { resume(args) }
    if (!r.arg1().toboolean()) {
        ScriptErrors.error(context, lastError ?: LuaError(r.arg(2).optjstring("Unknown coroutine error")))
    }
    return r
}

inline fun Logger.debug(f: () -> String) {
    if (isDebugEnabled) {
        debug(f())
    }
}
