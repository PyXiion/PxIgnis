package ru.pyxiion.ignis.pxdev

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.fabricmc.api.EnvType
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.server.MinecraftServer
import ru.pyxiion.ignis.IgnisRuntime
import ru.pyxiion.ignis.PxIgnis
import ru.pyxiion.ignis.luaFunction
import ru.pyxiion.ignis.luaVarFunction
import ru.pyxiion.ignis.runtime.Diagnostics
import ru.pyxiion.ignis.runtime.ReloadResult
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.runtime.ScriptRoots
import ru.pyxiion.ignis.runtime.ScriptWatchdog
import ru.pyxiion.ignis.sandbox.PluginModules
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaFunction
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaThread
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.Varargs
import ru.pyxiion.luanova.vm2.YieldContinuationException
import ru.pyxiion.luanova.vm2.lib.LuaContinuableFunction
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.StandardProtocolFamily
import java.nio.ByteBuffer
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.IllegalBlockingModeException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** A binary image in a workbench result; the encoder turns it into `{"$image": n}` plus uploaded bytes. */
class WireImage(val bytes: ByteArray, val mime: String = "image/png") {
    fun toLua(): LuaValue = LuaValue.userdataOf(this)
}

enum class SocketKind { HOME, COMPANION }

data class SocketRef(val instance: String, val kind: SocketKind)

class RemoteReply(val json: JsonObject, val images: List<ByteArray>)

/**
 * Opt-in workbench for one process: a private Unix socket at `$PXDEV_SOCKET_DIR/<PXDEV_INSTANCE>.home.sock`,
 * the `ext:pxdev` module for the Lua environment, and the async bridge for workbench submissions.
 *
 * Socket I/O and deadline scheduling run off the server thread. Lua and every [IgnisRuntime] field are touched only
 * through [MinecraftServer.execute]/[ru.pyxiion.ignis.api.AsyncLib.dispatch].
 */
class Workbench private constructor(
    private val socketDir: Path,
    val instance: String,
    val integrated: Boolean,
    private val gameDir: Path,
    private val configuredScriptRoot: Path?,
) {
    private val runtimeRef = AtomicReference<IgnisRuntime?>(null)
    private val token = AtomicReference<String?>(null)
    private val sessions = HashMap<String, Session>()
    private val pending = LinkedHashSet<Submission>()
    private val devTable = AtomicReference<LuaValue?>(null)
    @Volatile private var closed = false
    @Volatile private var ready = false
    @Volatile private var scriptRoot: String? = configuredScriptRoot?.toString()
    @Volatile private var playerSnapshot: Pair<String, String>? = null
    @Volatile private var socketSnapshot: List<SocketRef> = emptyList()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deadlines = ScheduledThreadPoolExecutor(1, ThreadFactory { r ->
        Thread(r, "pxdev-workbench-deadline").apply { isDaemon = true }
    })
    private val workers = Executors.newCachedThreadPool(ThreadFactory { r ->
        Thread(r, "pxdev-workbench-socket").apply { isDaemon = true }
    })
    private val listener: ServerSocketChannel
    private val socketPath: Path

    private inner class Session {
        val vars = LuaTable()
        var active: Submission? = null
        var pending: Submission? = null
        private var initialized = false
        val printFn: LuaFunction = luaVarFunction { args ->
            val target = active
            if (target != null) {
                val text = if (args.narg() == 0) "" else (1..args.narg()).joinToString("\t") { args.arg(it).tojstring() }
                appendOutput(target, text + "\n")
            }
            LuaValue.NONE
        }

        /** The session's own globals table: reads fall through to the scripts' globals, writes stay here. */
        fun environment(state: LuaState): LuaTable {
            if (!initialized) {
                initialized = true
                val globals = state.globals
                vars.setmetatable(LuaTable().apply {
                    rawset("__index", luaFunction { _, key -> globals.get(key) })
                })
                vars.rawset("_G", vars)
                vars.rawset("print", printFn)
            }
            return vars
        }
    }

    private class Reply(val json: JsonObject, val images: List<ByteArray>)

    /** One connection's exact submission, so an EOF cancels that submission and nothing else. */
    private class Caller(val channel: SocketChannel) {
        @Volatile var cancelled = false
        @Volatile var submission: Submission? = null
    }

    private class RemoteContinuation(val args: Varargs, val future: CompletableFuture<RemoteReply>)

    private class Submission(
        val future: CompletableFuture<Reply>,
        val timeoutMs: Long,
        val name: String,
        val session: String?,
        val sessionRef: Session?,
        val startCursor: Long,
        val deadlineAt: Long,
    ) {
        val done = AtomicBoolean()
        val output = StringBuilder()
        val channels = ConcurrentHashMap.newKeySet<SocketChannel>()
        var deadline: ScheduledFuture<*>? = null
        var thread: LuaThread? = null
    }

    init {
        if (Files.exists(socketDir, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(socketDir)) {
            throw IOException("PXDEV_SOCKET_DIR must not be a symlink")
        }
        val attrs = Files.readAttributes(socketDir, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!attrs.isDirectory) throw IOException("PXDEV_SOCKET_DIR must be a directory")
        val permissions = Files.getPosixFilePermissions(socketDir, LinkOption.NOFOLLOW_LINKS)
        val allowed = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
        if (!allowed.containsAll(permissions)) throw IOException("PXDEV_SOCKET_DIR must be owner-only (0700)")
        socketPath = socketDir.resolve("$instance.home.sock")
        if (socketPath.toString().toByteArray(StandardCharsets.UTF_8).size >= 108) {
            throw IOException("PXDEV socket path is too long")
        }
        if (Files.exists(socketPath, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("PXDEV socket already exists: $socketPath")
        }
        listener = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
        try {
            listener.bind(UnixDomainSocketAddress.of(socketPath))
            Files.setPosixFilePermissions(socketPath, PosixFilePermissions.fromString("rw-------"))
        } catch (e: Throwable) {
            listener.close()
            throw e
        }
        Thread(Runnable { acceptLoop() }, "pxdev-workbench-accept").apply {
            isDaemon = true
            start()
        }
        Diagnostics.start(instance)
        ScriptErrors.sink = { message ->
            Diagnostics.record(message.severity.name.lowercase(), message.context, message.text)
        }
        Diagnostics.record("info", "startup", "workbench listening on $socketPath")
        socketSnapshot = scanInstances()
        workers.execute(Runnable { refreshInstances() })
    }

    // ── Lifecycle ──────────────────────────────────────────────────────

    fun attach(runtime: IgnisRuntime) {
        closed = false
        ready = false
        scriptRoot = runtime.scriptRoots.firstOrNull()?.toString() ?: configuredScriptRoot?.toString()
        runtimeRef.set(runtime)
        updatePlayers()
        workers.execute(Runnable { refreshInstances() })
        token.set(newToken())
        devTable.set(null)
        sessions.clear()
        Diagnostics.record("info", "startup", "runtime attached to workbench")
    }

    fun detach() {
        ready = false
        playerSnapshot = null
        cancelAll("server stopped")
        sessions.clear()
        devTable.set(null)
        runtimeRef.set(null)
        token.set(null)
    }

    fun beginEnvironment() {
        devTable.set(null)
    }

    /** Refreshes the status player snapshot. Server thread only. */
    fun updatePlayers() {
        val server = runtimeRef.get()?.server ?: return
        playerSnapshot = server.playerList.players.firstOrNull()?.let {
            it.uuid.toString() to it.level().dimension().identifier().toString()
        }
    }

    /**
     * Called after a reload passed compilation, immediately before the old environment is torn down. From this
     * point the old sessions and pending submissions cannot be resumed, even if the rebuild later throws.
     */
    fun onTeardown() {
        ready = false
        token.set(newToken())
        sessions.clear()
        devTable.set(null)
        cancelAll("scripts reloaded")
    }

    /** Called at the end of [IgnisRuntime.reload], on the server thread. */
    fun onReload(result: ReloadResult) {
        updatePlayers()
        if (!result.applied) {
            Diagnostics.record(
                "error", "reload",
                "reload rejected; running scripts kept: " + result.errors.joinToString("; ").take(2000),
            )
            return
        }
        ready = true
        Diagnostics.record(
            "info", "reload",
            "reload applied: ${result.files.size} file(s), ${result.errors.size} error(s)",
        )
    }

    fun onShutdown() {
        closed = true
        ready = false
        playerSnapshot = null
        token.set(null)
        cancelAll("workbench home shut down")
        sessions.clear()
        devTable.set(null)
    }

    // ── ext:pxdev registration ─────────────────────────────────────────

    /** Wraps the plugin module source so that only an enabled workbench answers `require "ext:pxdev"`. */
    fun modules(base: PluginModules): PluginModules = PluginModules { id, sub, caller ->
        if (id != "pxdev") return@PluginModules base.load(id, sub, caller)
        if (sub != null) throw LuaError("plugin 'pxdev' has no module '$sub'")
        val cached = devTable.get()
        if (cached != null) return@PluginModules cached
        val built = try {
            DevModule(this).build()
        } catch (e: LuaError) {
            throw e
        } catch (e: Throwable) {
            throw LuaError("ext:pxdev: ${e.message ?: e.javaClass.simpleName}")
        }
        devTable.set(built)
        built
    }

    // ── ext:pxdev transport ────────────────────────────────────────────

    val server: MinecraftServer? get() = runtimeRef.get()?.server

    fun instances(): List<SocketRef> = socketSnapshot

    private fun refreshInstances() {
        socketSnapshot = scanInstances()
    }

    private fun scanInstances(): List<SocketRef> {
        if (!Files.isDirectory(socketDir)) return emptyList()
        val found = mutableListOf<SocketRef>()
        try {
            Files.newDirectoryStream(socketDir, "*.sock").use { stream ->
                for (path in stream) {
                    val name = path.fileName.toString()
                    val kind = when {
                        name.endsWith(".home.sock") -> SocketKind.HOME
                        name.endsWith(".client.sock") -> SocketKind.COMPANION
                        else -> continue
                    }
                    val instance = name.removeSuffix(if (kind == SocketKind.HOME) ".home.sock" else ".client.sock")
                    if (INSTANCE.matches(instance)) found += SocketRef(instance, kind)
                }
            }
        } catch (e: IOException) {
            PxIgnis.logger.warn("workbench: cannot list $socketDir: ${e.message}")
        }
        return found.sortedWith(compareBy({ it.kind }, { it.instance }))
    }

    fun request(instance: String, kind: SocketKind, request: JsonObject, timeoutMs: Long): RemoteReply =
        request(instance, kind, request, timeoutMs, {}, {})

    private fun request(
        instance: String,
        kind: SocketKind,
        request: JsonObject,
        timeoutMs: Long,
        register: (SocketChannel) -> Unit,
        unregister: (SocketChannel) -> Unit,
    ): RemoteReply {
        check(Thread.currentThread() !== ScriptWatchdog.serverThread) {
            "workbench socket request must not run on the server thread"
        }
        requireInstance(instance)
        val path = socketDir.resolve("$instance.${if (kind == SocketKind.HOME) "home" else "client"}.sock")
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw LuaError("'$instance' is not listening")
        }
        val channel = try {
            SocketChannel.open(UnixDomainSocketAddress.of(path))
        } catch (e: IOException) {
            throw LuaError("cannot connect to '$instance': ${e.message}")
        }
        register(channel)
        val timer = deadlines.schedule(Runnable { runCatching { channel.close() } }, timeoutMs, TimeUnit.MILLISECONDS)
        try {
            val input = BufferedInputStream(Channels.newInputStream(channel), 8192)
            val output = BufferedOutputStream(Channels.newOutputStream(channel), 8192)
            writeLine(output, request)
            val line = readLine(input, MAX_REPLY_LINE)
            val json = try {
                JsonParser.parseString(String(line, StandardCharsets.UTF_8)).asJsonObject
            } catch (e: Exception) {
                throw LuaError("'$instance' sent an invalid reply")
            }
            val images = readImages(json, input)
            if (kind == SocketKind.HOME) forwardDiagnostics(instance, json)
            if (!json.get("ok").let { it != null && it.isJsonPrimitive && it.asBoolean }) {
                throw LuaError(json.get("error")?.takeIf { it.isJsonPrimitive }?.asString ?: "'$instance' rejected the request")
            }
            return RemoteReply(json, images)
        } catch (e: LuaError) {
            throw e
        } catch (e: IOException) {
            throw LuaError("request to '$instance' failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            timer.cancel(false)
            runCatching { channel.close() }
            unregister(channel)
        }
    }

    fun suspendRequest(
        instance: String,
        kind: SocketKind,
        timeoutMs: Long,
        build: (Varargs) -> JsonObject,
        decode: (RemoteReply, Varargs) -> Varargs,
    ): LuaFunction = object : LuaContinuableFunction<RemoteContinuation>() {
        override fun invoke(args: Varargs, continuation: RemoteContinuation?): Varargs {
            if (continuation != null) {
                val reply = try {
                    continuation.future.join()
                } catch (e: CompletionException) {
                    throw LuaError(e.cause?.message ?: "remote request failed")
                } catch (e: java.util.concurrent.CancellationException) {
                    throw LuaError("remote request cancelled")
                }
                return decode(reply, continuation.args)
            }
            val state = LuaState.current() ?: throw LuaError("remote request requires a Lua state")
            val thread = state.currentThread
            if (thread == null || thread.isMainThread) throw LuaError("cannot yield from main thread")
            val request = build(args)
            val submission = thread.executionContext as? Submission
            if (submission != null && submission.done.get()) throw LuaError("submission is no longer active")
            val future = CompletableFuture<RemoteReply>()
            val generation = runtimeRef.get()?.api?.asyncLib?.generation ?: -1
            val remainingMs = submission?.let { (it.deadlineAt - System.nanoTime()) / 1_000_000 }
            val effectiveTimeout = if (remainingMs != null) minOf(timeoutMs, remainingMs).coerceAtLeast(1) else timeoutMs
            scope.launch {
                try {
                    future.complete(request(
                        instance, kind, request, effectiveTimeout,
                        register = { channel ->
                            if (submission != null) {
                                submission.channels.add(channel)
                                if (submission.done.get() && submission.channels.remove(channel)) {
                                    runCatching { channel.close() }
                                }
                            }
                        },
                        unregister = { channel -> submission?.channels?.remove(channel) },
                    ))
                } catch (e: Throwable) {
                    future.completeExceptionally(e)
                }
            }
            future.whenComplete { _, _ ->
                if (submission?.done?.get() == true) return@whenComplete
                val runtime = runtimeRef.get() ?: return@whenComplete
                if (generation != runtime.api.asyncLib.generation) return@whenComplete
                runtime.api.asyncLib.dispatch {
                    thread.resumeHandler?.resume(thread, LuaValue.NONE)
                }
            }
            throw YieldContinuationException(this, args, RemoteContinuation(args, future))
        }
    }

    // ── Socket server ──────────────────────────────────────────────────

    private fun acceptLoop() {
        while (listener.isOpen) {
            try {
                val connection = listener.accept()
                workers.execute { serve(connection) }
            } catch (e: IOException) {
                if (!listener.isOpen) return
                PxIgnis.logger.warn("workbench: accept failed: ${e.message}")
            }
        }
    }

    private fun serve(connection: SocketChannel) {
        try {
            connection.use { channel ->
                val input = BufferedInputStream(Channels.newInputStream(channel), 8192)
                val output = BufferedOutputStream(Channels.newOutputStream(channel), 8192)
                val line = try {
                    readLine(input, MAX_REQUEST_LINE)
                } catch (e: IOException) {
                    writeReply(output, errorReply("invalid_request", "request is not a single JSON line"))
                    return
                }
                val request = try {
                    JsonParser.parseString(String(line, StandardCharsets.UTF_8)).asJsonObject
                } catch (e: Exception) {
                    writeReply(output, errorReply("invalid_request", "request is not a JSON object"))
                    return
                }
                val reply = try {
                    route(request, channel)
                } catch (e: IllegalArgumentException) {
                    errorReply("invalid_request", e.message ?: "invalid request")
                } catch (e: Throwable) {
                    PxIgnis.logger.error("workbench: request failed", e)
                    errorReply("failed", e.message ?: e.javaClass.simpleName)
                }
                writeReply(output, reply)
            }
        } catch (e: IOException) {
            // One request per connection: a client that leaves early simply gets no reply.
        } catch (e: Throwable) {
            PxIgnis.logger.error("workbench: connection failed", e)
        }
    }

    private fun route(request: JsonObject, channel: SocketChannel): Reply {
        val op = requireString(request, "op", 64)
        if (op == "submit" || op == "call") refreshInstances()
        return when (op) {
            "status" -> Reply(statusJson(), emptyList())
            "diagnostics" -> diagnosticsReply(request)
            "submit" -> {
                val caller = Caller(channel)
                awaitReply(submit(request, caller), submitWaitMillis(request), caller)
            }
            "call" -> {
                val caller = Caller(channel)
                awaitReply(call(request, caller), submitWaitMillis(request), caller)
            }
            "reload" -> awaitReply(reload(), RELOAD_TIMEOUT_MS, null)
            else -> errorReply("invalid_request", "unknown op '$op'")
        }
    }

    private fun diagnosticsReply(request: JsonObject): Reply {
        val cursor = request.get("cursor")?.takeIf { !it.isJsonNull }?.let { element ->
            requireNumber(element, "cursor").toLong()
        }
        val limit = request.get("limit")?.takeIf { !it.isJsonNull }?.let { element ->
            requireNumber(element, "limit").toInt().coerceIn(1, Diagnostics.CAPACITY)
        } ?: 128
        val page = Diagnostics.since(cursor, limit)
        val json = JsonObject()
        json.addProperty("ok", true)
        json.add("diagnostics", diagnosticsArray(page.entries))
        json.addProperty("cursor", page.cursor)
        json.addProperty("gap", page.gap)
        return Reply(json, emptyList())
    }

    private fun submit(request: JsonObject, caller: Caller): CompletableFuture<Reply> {
        val acceptedAt = System.nanoTime()
        val source = requireString(request, "source", MAX_SOURCE)
        if (source.isBlank()) throw IllegalArgumentException("'source' is empty")
        val name = requireString(request, "name", 512)
        val sessionName = optionalString(request, "session")?.also {
            require(SESSION_NAME.matches(it)) { "'session' must match [A-Za-z0-9._-]{1,64}" }
        }
        val sessionToken = optionalString(request, "session_token")
        val timeoutMs = timeoutMillis(request)
        val future = CompletableFuture<Reply>()
        val startCursor = Diagnostics.mark()
        val runtime = runtimeRef.get()
        if (runtime == null) {
            future.complete(errorReply("unavailable", "workbench home is not running"))
            return future
        }
        if (!onServer(runtime) {
            updatePlayers()
            if (!checkToken(sessionToken)) {
                future.complete(staleReply())
                return@onServer
            }
            if (!runtime.loaded) {
                future.complete(errorReply("unavailable", "scripts are not loaded"))
                return@onServer
            }
            val session = if (sessionName == null) Session() else
                sessions.getOrPut(sessionName) { Session() }
            val pendingSubmission = session.pending
            if (pendingSubmission != null && !pendingSubmission.done.get()) {
                future.complete(busyReply(sessionName))
                return@onServer
            }
            val deadlineAt = acceptedAt + timeoutMs * 1_000_000
            val submission = Submission(future, timeoutMs, name, sessionName, session, startCursor, deadlineAt)
            caller.submission = submission
            session.pending = submission
            pending += submission
            if (caller.cancelled) {
                finishError(submission, "cancelled", "the caller disconnected before the submission started")
                return@onServer
            }
            if (System.nanoTime() > deadlineAt) {
                finishError(submission, "timeout", "submission exceeded ${submission.timeoutMs} ms before it started")
                return@onServer
            }
            scheduleDeadline(submission)
            val env = session.environment(runtime.luaState)
            val function = try {
                runtime.luaState.load(ByteArrayInputStream(source.toByteArray(StandardCharsets.UTF_8)), name, "t", env)
            } catch (e: Throwable) {
                val message = messageOf(e)
                finishError(submission, "error", if (message.startsWith(name)) message else "$name: $message")
                return@onServer
            }
            val thread = LuaThread(runtime.luaState, function)
            submission.thread = thread
            thread.executionContext = submission
            thread.resumeHandler = LuaThread.ResumeHandler { resumed, args ->
                dispatchResume(submission, resumed, args)
            }
            resumeRoot(submission, thread, LuaValue.NONE)
        }) {
            future.complete(errorReply("unavailable", "home server is stopping"))
        }
        return future
    }

    private fun call(request: JsonObject, caller: Caller): CompletableFuture<Reply> {
        val acceptedAt = System.nanoTime()
        val module = requireString(request, "module", 512)
        val functionName = requireString(request, "fn", 256)
        val argsElement = request.get("args") ?: JsonArray()
        if (!argsElement.isJsonArray) throw IllegalArgumentException("'args' must be an array")
        val args = argsElement.asJsonArray
        val sessionToken = optionalString(request, "session_token")
        val timeoutMs = timeoutMillis(request)
        val future = CompletableFuture<Reply>()
        val startCursor = Diagnostics.mark()
        val runtime = runtimeRef.get()
        if (runtime == null) {
            future.complete(errorReply("unavailable", "workbench home is not running"))
            return future
        }
        if (!onServer(runtime) {
            updatePlayers()
            if (!checkToken(sessionToken)) {
                future.complete(staleReply())
                return@onServer
            }
            if (!runtime.loaded) {
                future.complete(errorReply("unavailable", "scripts are not loaded"))
                return@onServer
            }
            val deadlineAt = acceptedAt + timeoutMs * 1_000_000
            val submission = Submission(future, timeoutMs, "call $module.$functionName", null, null, startCursor, deadlineAt)
            caller.submission = submission
            pending += submission
            if (caller.cancelled) {
                finishError(submission, "cancelled", "the caller disconnected before the call started")
                return@onServer
            }
            if (System.nanoTime() > deadlineAt) {
                finishError(submission, "timeout", "call exceeded ${submission.timeoutMs} ms before it started")
                return@onServer
            }
            scheduleDeadline(submission)
            try {
                val state = runtime.luaState
                val luaArgs = WireValues.decodeArguments(args)
                val moduleValue = ScriptWatchdog.guard { state.globals.get("require").call(LuaValue.valueOf(module)) }
                val target = ScriptWatchdog.guard {
                    when {
                        moduleValue.istable() -> moduleValue.get(functionName)
                        else -> throw LuaError("module '$module' did not return a table")
                    }
                }
                if (!target.isfunction()) throw LuaError("module '$module' has no function '$functionName'")
                val thread = LuaThread(state, target)
                submission.thread = thread
                thread.executionContext = submission
                thread.resumeHandler = LuaThread.ResumeHandler { resumed, resumeArgs ->
                    dispatchResume(submission, resumed, resumeArgs)
                }
                resumeRoot(submission, thread, luaArgs)
            } catch (e: Throwable) {
                finishError(submission, "error", messageOf(e))
            }
        }) {
            future.complete(errorReply("unavailable", "home server is stopping"))
        }
        return future
    }

    private fun reload(): CompletableFuture<Reply> {
        val future = CompletableFuture<Reply>()
        val runtime = runtimeRef.get() ?: run {
            future.complete(errorReply("unavailable", "workbench home is not running"))
            return future
        }
        val startCursor = Diagnostics.mark()
        if (!onServer(runtime) {
            val json = JsonObject()
            try {
                val result = runtime.reload()
                val status = when {
                    !result.applied -> "rejected"
                    result.errors.isEmpty() -> "applied"
                    else -> "applied_with_errors"
                }
                json.addProperty("ok", result.applied)
                json.addProperty("status", status)
                addDiagnostics(json, startCursor)
                token.get()?.let { json.addProperty("session_token", it) }
                if (result.errors.isNotEmpty()) {
                    json.addProperty("error", result.errors.joinToString("; ").take(4000))
                }
            } catch (e: Throwable) {
                PxIgnis.logger.error("workbench: reload failed", e)
                json.addProperty("ok", false)
                json.addProperty("status", "failed_or_unknown")
                addDiagnostics(json, startCursor)
                json.addProperty("error", messageOf(e))
            }
            future.complete(Reply(json, emptyList()))
        }) {
            future.complete(errorReply("unavailable", "home server is stopping"))
        }
        return future
    }

    // ── Lua execution ──────────────────────────────────────────────────

    private fun appendOutput(submission: Submission, text: String) {
        if (submission.output.length >= MAX_OUTPUT) return
        submission.output.append(text)
        if (submission.output.length > MAX_OUTPUT) {
            submission.output.setLength(MAX_OUTPUT)
            submission.output.append("\n[output truncated]\n")
        }
    }

    private fun resumeRoot(submission: Submission, thread: LuaThread, args: Varargs) {
        if (submission.done.get()) return
        if (System.nanoTime() > submission.deadlineAt) {
            finishError(submission, "timeout", "submission exceeded ${submission.timeoutMs} ms")
            return
        }
        val session = submission.sessionRef
        val previous = session?.active
        session?.active = submission
        try {
            val result = ScriptWatchdog.guard { thread.resume(args) }
            afterResume(submission, thread, result)
        } catch (e: Throwable) {
            if (thread === submission.thread) finishError(submission, "error", messageOf(e))
            else ScriptErrors.error("workbench async", e)
        } finally {
            session?.active = previous
        }
    }

    private fun dispatchResume(submission: Submission, thread: LuaThread, args: Varargs) {
        if (submission.done.get()) return
        val runtime = runtimeRef.get() ?: return
        runtime.api.asyncLib.dispatch { resumeRoot(submission, thread, args) }
    }

    private fun afterResume(submission: Submission, thread: LuaThread, result: Varargs) {
        if (thread !== submission.thread || thread.status != "dead") return
        if (System.nanoTime() > submission.deadlineAt) {
            finishError(submission, "timeout", "submission exceeded ${submission.timeoutMs} ms")
            return
        }
        val ok = result.arg1().toboolean()
        if (!ok) {
            val cause = thread.lastError
            finishError(submission, "error", cause?.message ?: result.arg(2).optjstring("chunk failed"))
            return
        }
        finishValues(submission, result.subargs(2))
    }

    private fun finishValues(submission: Submission, values: Varargs) {
        if (submission.done.get()) return
        val encoded = try {
            WireValues.encode(values)
        } catch (e: Throwable) {
            finishError(submission, "error", "cannot serialize result: ${messageOf(e)}")
            return
        }
        val json = JsonObject()
        json.addProperty("ok", true)
        json.addProperty("status", "ok")
        json.add("values", encoded.values)
        json.addProperty("output", submission.output.toString())
        addSession(json, submission)
        addDiagnostics(json, submission.startCursor)
        addImages(json, encoded.images)
        if (json.toString().toByteArray(StandardCharsets.UTF_8).size > MAX_REPLY_LINE) {
            finishError(submission, "error", "result is larger than $MAX_REPLY_LINE bytes")
            return
        }
        if (!submission.done.compareAndSet(false, true)) return
        submission.deadline?.cancel(false)
        pending.remove(submission)
        clearPending(submission)
        for (channel in submission.channels) runCatching { channel.close() }
        submission.channels.clear()
        submission.future.complete(Reply(json, encoded.images.map { it.bytes }))
    }

    private fun finishError(submission: Submission, status: String, error: String) {
        if (!submission.done.compareAndSet(false, true)) return
        submission.deadline?.cancel(false)
        pending.remove(submission)
        clearPending(submission)
        for (channel in submission.channels) runCatching { channel.close() }
        submission.channels.clear()
        val json = JsonObject()
        json.addProperty("ok", false)
        json.addProperty("status", status)
        json.addProperty("output", submission.output.toString())
        json.addProperty("error", error.take(MAX_ERROR))
        addSession(json, submission)
        addDiagnostics(json, submission.startCursor)
        submission.future.complete(Reply(json, emptyList()))
    }

    private fun clearPending(submission: Submission) {
        val session = submission.sessionRef ?: return
        if (session.pending === submission) session.pending = null
    }

    private fun addSession(json: JsonObject, submission: Submission) {
        if (submission.session == null) json.add("session", JsonNull.INSTANCE) else json.addProperty("session", submission.session)
        val current = token.get()
        if (current == null) json.add("session_token", JsonNull.INSTANCE) else json.addProperty("session_token", current)
    }

    private fun addDiagnostics(json: JsonObject, startCursor: Long) {
        val page = Diagnostics.since(startCursor, Diagnostics.CAPACITY)
        json.add("diagnostics", diagnosticsArray(page.entries))
        val last = page.entries.lastOrNull()?.seq
        val truncated = page.entries.size == Diagnostics.CAPACITY && last != null && last < page.cursor - 1
        json.addProperty("diagnostics_gap", page.gap || truncated)
        json.addProperty("diagnostics_cursor", page.cursor)
    }

    private fun scheduleDeadline(submission: Submission) {
        val remaining = ((submission.deadlineAt - System.nanoTime()) / 1_000_000).coerceAtLeast(1)
        submission.deadline = deadlines.schedule(Runnable {
            val runtime = runtimeRef.get()
            if (runtime == null) {
                finishError(submission, "timeout", "submission exceeded ${submission.timeoutMs} ms")
            } else {
                try {
                    runtime.server.execute { timeout(submission) }
                } catch (_: Throwable) {
                    // The server is gone; shutdown completes pending submissions.
                }
            }
        }, remaining, TimeUnit.MILLISECONDS)
    }

    private fun timeout(submission: Submission) {
        finishError(submission, "timeout", "submission exceeded ${submission.timeoutMs} ms")
    }

    private fun cancelAll(reason: String) {
        for (submission in pending.toList()) {
            finishError(submission, "cancelled", reason)
        }
    }

    /** A non-blocking peek: true when the peer closed its side before we started work. */
    private fun peerGone(channel: SocketChannel): Boolean {
        if (!channel.isOpen) return true
        return try {
            val blocking = channel.isBlocking
            channel.configureBlocking(false)
            val read = channel.read(ByteBuffer.allocate(1))
            channel.configureBlocking(blocking)
            read < 0
        } catch (_: IOException) {
            true
        } catch (_: IllegalBlockingModeException) {
            false
        }
    }

    private fun onServer(runtime: IgnisRuntime, block: () -> Unit): Boolean = try {
        runtime.server.execute(Runnable(block))
        true
    } catch (e: Throwable) {
        PxIgnis.logger.warn("workbench: server queue rejected a request: ${e.message}")
        false
    }

    private fun checkToken(sessionToken: String?): Boolean =
        sessionToken == null || sessionToken == token.get()

    private fun staleReply(): Reply {
        val json = JsonObject()
        json.addProperty("ok", false)
        json.addProperty("status", "stale_session")
        json.addProperty("error", "the home runtime was restarted or reloaded; attach again")
        val current = token.get()
        if (current == null) json.add("session_token", JsonNull.INSTANCE) else json.addProperty("session_token", current)
        json.addProperty("diagnostics_cursor", Diagnostics.mark())
        return Reply(json, emptyList())
    }

    private fun busyReply(session: String?): Reply {
        val json = JsonObject()
        json.addProperty("ok", false)
        json.addProperty("status", "busy")
        if (session == null) json.add("session", JsonNull.INSTANCE) else json.addProperty("session", session)
        json.addProperty("error", "session '${session ?: ""}' has a pending submission")
        token.get()?.let { json.addProperty("session_token", it) }
        json.addProperty("diagnostics_cursor", Diagnostics.mark())
        return Reply(json, emptyList())
    }

    private fun statusJson(): JsonObject {
        val json = JsonObject()
        json.addProperty("ok", true)
        json.addProperty("instance", instance)
        json.addProperty("mode", if (integrated) "client" else "server")
        json.addProperty("integrated", integrated)
        json.addProperty("state", when {
            closed -> "closed"
            ready -> "ready"
            else -> "starting"
        })
        val port = if (integrated) null else System.getenv("PXDEV_GAME_PORT")?.toIntOrNull()
        if (port == null) {
            json.add("host", JsonNull.INSTANCE)
            json.add("port", JsonNull.INSTANCE)
        } else {
            json.addProperty("host", "127.0.0.1")
            json.addProperty("port", port)
        }
        val player = playerSnapshot
        if (player == null) {
            json.add("player_uuid", JsonNull.INSTANCE)
            json.add("dimension", JsonNull.INSTANCE)
        } else {
            json.addProperty("player_uuid", player.first)
            json.addProperty("dimension", player.second)
        }
        val sessionToken = if (ready && !closed) token.get() else null
        if (sessionToken == null) json.add("session_token", JsonNull.INSTANCE) else json.addProperty("session_token", sessionToken)
        json.addProperty("diagnostics_cursor", Diagnostics.mark())
        val root = scriptRoot
        if (root == null) json.add("scripts_root", JsonNull.INSTANCE) else json.addProperty("scripts_root", root)
        json.addProperty("game_dir", gameDir.toString())
        return json
    }

    /** Copies a remote home's execution diagnostics into the local stream, tagged with their emitter. */
    private fun forwardDiagnostics(emitter: String, reply: JsonObject) {
        val array = reply.get("diagnostics")?.takeIf { it.isJsonArray }?.asJsonArray ?: return
        val limit = minOf(array.size(), Diagnostics.CAPACITY)
        for (index in 0 until limit) {
            val entry = array.get(index).takeIf { it.isJsonObject }?.asJsonObject ?: continue
            fun text(name: String): String? = entry.get(name)?.takeIf { it.isJsonPrimitive }?.asString
            val sourceInstance = text("instance") ?: emitter
            if (sourceInstance == instance) continue
            val message = text("message") ?: continue
            Diagnostics.recordFrom(
                sourceInstance,
                text("severity") ?: "error",
                text("context") ?: "remote",
                message,
                text("source"),
            )
        }
    }

    private fun diagnosticsArray(entries: List<Diagnostics.Entry>): JsonArray {
        val array = JsonArray()
        for (entry in entries) {
            val json = JsonObject()
            json.addProperty("seq", entry.seq)
            json.addProperty("severity", entry.severity)
            json.addProperty("instance", entry.instance)
            json.addProperty("context", entry.context)
            json.addProperty("message", entry.message)
            entry.source?.let { json.addProperty("source", it) }
            array.add(json)
        }
        return array
    }

    // ── Wire helpers ───────────────────────────────────────────────────

    private fun errorReply(status: String, message: String): Reply {
        val json = JsonObject()
        json.addProperty("ok", false)
        json.addProperty("status", status)
        json.addProperty("error", message.take(MAX_ERROR))
        json.addProperty("diagnostics_cursor", Diagnostics.mark())
        return Reply(json, emptyList())
    }

    private fun addImages(json: JsonObject, images: List<WireImage>) {
        if (images.isEmpty()) return
        val array = JsonArray()
        for (image in images) {
            val entry = JsonObject()
            entry.addProperty("bytes", image.bytes.size)
            entry.addProperty("mime", image.mime)
            array.add(entry)
        }
        json.add("images", array)
    }

    private fun writeReply(output: OutputStream, reply: Reply) {
        writeLine(output, reply.json)
        for (image in reply.images) output.write(image)
        output.flush()
    }

    private fun writeLine(output: OutputStream, json: JsonObject) {
        val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_REPLY_LINE) throw IOException("reply line is too large")
        output.write(bytes)
        output.write('\n'.code)
        output.flush()
    }

    private fun readLine(input: InputStream, limit: Int): ByteArray {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) {
                if (buffer.size() == 0) throw EOFException("connection closed before a request")
                throw IOException("request line is incomplete")
            }
            if (byte == '\n'.code) return buffer.toByteArray()
            buffer.write(byte)
            if (buffer.size() > limit) throw IOException("request line is too long")
        }
    }

    private fun readImages(json: JsonObject, input: InputStream): List<ByteArray> {
        val counts = mutableListOf<Int>()
        val images = json.get("images")
        if (images != null && images.isJsonArray) {
            for (entry in images.asJsonArray) {
                if (!entry.isJsonObject) throw IOException("invalid image metadata")
                counts += entry.asJsonObject.get("bytes")?.asInt ?: throw IOException("image entry has no byte count")
            }
        } else {
            json.get("png_bytes")?.takeIf { it.isJsonPrimitive }?.asInt?.let { counts += it }
        }
        if (counts.size > WireValues.MAX_IMAGES) throw IOException("too many images")
        var total = 0
        return counts.map { count ->
            if (count < 0 || count > WireValues.MAX_IMAGE) throw IOException("invalid image size")
            total += count
            if (total > WireValues.MAX_TOTAL_IMAGE) throw IOException("images are too large")
            val bytes = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(bytes, offset, count - offset)
                if (read < 0) throw EOFException("connection closed inside an image")
                offset += read
            }
            bytes
        }
    }

    private fun awaitReply(future: CompletableFuture<Reply>, timeoutMs: Long, caller: Caller?): Reply {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val remaining = (deadline - System.nanoTime()) / 1_000_000
            if (remaining <= 0) {
                if (caller != null) cancelCaller(caller, "request timed out")
                future.cancel(true)
                return errorReply("timeout", "home did not answer in $timeoutMs ms")
            }
            try {
                return future.get(minOf(remaining, 100L), TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (caller != null && !caller.cancelled && peerGone(caller.channel)) {
                    cancelCaller(caller, "caller disconnected")
                    try {
                        return future.get(5, TimeUnit.SECONDS)
                    } catch (_: Exception) {
                        future.cancel(true)
                        return errorReply("cancelled", "caller disconnected")
                    }
                }
            } catch (e: java.util.concurrent.ExecutionException) {
                return errorReply("failed", e.cause?.message ?: "request failed")
            } catch (_: java.util.concurrent.CancellationException) {
                return errorReply("cancelled", "request cancelled")
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return errorReply("cancelled", "request interrupted")
            }
        }
    }

    /** Cancels the exact submission owned by [caller]; never another session's work. */
    private fun cancelCaller(caller: Caller, reason: String) {
        caller.cancelled = true
        val submission = caller.submission ?: return
        val runtime = runtimeRef.get() ?: return
        try {
            runtime.server.execute(Runnable { finishError(submission, "cancelled", reason) })
        } catch (_: Throwable) {
            finishError(submission, "cancelled", reason)
        }
    }

    // ── Request parsing ────────────────────────────────────────────────

    private fun requireString(request: JsonObject, name: String, max: Int): String {
        val value = optionalString(request, name) ?: throw IllegalArgumentException("missing string field '$name'")
        if (value.length > max) throw IllegalArgumentException("'$name' is longer than $max characters")
        return value
    }

    private fun optionalString(request: JsonObject, name: String): String? {
        val element = request.get(name) ?: return null
        if (element.isJsonNull) return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
            throw IllegalArgumentException("'$name' must be a string")
        }
        return element.asString
    }

    private fun requireNumber(element: JsonElement, name: String): Number {
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
            throw IllegalArgumentException("'$name' must be a number")
        }
        return try {
            element.asBigDecimal
        } catch (e: NumberFormatException) {
            throw IllegalArgumentException("'$name' must be a number")
        }
    }

    private fun timeoutMillis(request: JsonObject): Long {
        val element = request.get("timeout_ms") ?: return DEFAULT_TIMEOUT_MS
        if (element.isJsonNull) return DEFAULT_TIMEOUT_MS
        val value = requireNumber(element, "timeout_ms").toLong()
        return value.coerceIn(1, MAX_TIMEOUT_MS)
    }

    private fun submitWaitMillis(request: JsonObject): Long =
        (timeoutMillis(request) + 10_000).coerceAtMost(MAX_TIMEOUT_MS + 10_000)

    private fun requireInstance(instance: String) {
        require(INSTANCE.matches(instance)) { "invalid instance name '$instance'" }
    }

    private fun messageOf(error: Throwable): String = when (error) {
        is LuaError -> error.message ?: error.toString()
        else -> error.message ?: error.javaClass.simpleName
    }

    private fun newToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val ENV_SOCKET_DIR = "PXDEV_SOCKET_DIR"
        private const val ENV_INSTANCE = "PXDEV_INSTANCE"
        private val INSTANCE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        private val SESSION_NAME = Regex("[A-Za-z0-9._-]{1,64}")
        private val random = SecureRandom()

        const val MAX_REQUEST_LINE = 1024 * 1024
        const val MAX_REPLY_LINE = 8 * 1024 * 1024
        const val MAX_SOURCE = 1024 * 1024
        const val MAX_OUTPUT = 1024 * 1024
        const val MAX_ERROR = 64 * 1024
        const val DEFAULT_TIMEOUT_MS = 30_000L
        const val MAX_TIMEOUT_MS = 600_000L
        const val RELOAD_TIMEOUT_MS = 120_000L

        /** Starts the listener when both environment variables are present and valid; null otherwise. */
        fun start(): Workbench? {
            val rawDir = System.getenv(ENV_SOCKET_DIR) ?: return null
            val instance = System.getenv(ENV_INSTANCE)
            if (instance == null) {
                PxIgnis.logger.warn("$ENV_SOCKET_DIR is set but $ENV_INSTANCE is not; the workbench stays off")
                return null
            }
            if (!INSTANCE.matches(instance)) {
                PxIgnis.logger.warn("$ENV_INSTANCE '$instance' is invalid; the workbench stays off")
                return null
            }
            val directory = try {
                Path.of(rawDir)
            } catch (e: Exception) {
                PxIgnis.logger.warn("$ENV_SOCKET_DIR is not a valid path; the workbench stays off")
                return null
            }
            if (!directory.isAbsolute) {
                PxIgnis.logger.warn("$ENV_SOCKET_DIR must be absolute; the workbench stays off")
                return null
            }
            val loader = FabricLoader.getInstance()
            val roots = try {
                ScriptRoots.configured(loader.gameDir, loader.configDir)
            } catch (_: Throwable) {
                emptyList()
            }
            return try {
                Workbench(
                    directory,
                    instance,
                    loader.environmentType == EnvType.CLIENT,
                    loader.gameDir,
                    roots.firstOrNull(),
                )
            } catch (e: Throwable) {
                PxIgnis.logger.error("PxDev workbench could not start: ${e.message}", e)
                null
            }
        }
    }
}
