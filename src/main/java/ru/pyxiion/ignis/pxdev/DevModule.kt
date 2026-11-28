package ru.pyxiion.ignis.pxdev

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import ru.pyxiion.ignis.api.Vector.Companion.toVec3d
import ru.pyxiion.ignis.api.util.metaTable
import ru.pyxiion.ignis.api.wrapper.PlayerWrap
import ru.pyxiion.ignis.luaFunction
import ru.pyxiion.ignis.luaFunctionZero
import ru.pyxiion.ignis.luaVarFunction
import ru.pyxiion.ignis.toLua
import ru.pyxiion.ignis.unwrapOrNull
import ru.pyxiion.ignis.wrapObject
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.Varargs
import ru.pyxiion.luanova.vm2.lib.VarArgFunction
import java.util.UUID

/**
 * `require("ext:pxdev")` of the workbench environment: managed client handles, authority discovery and calls into
 * another managed home. One instance per Lua environment; [build] runs on the server thread and returns the module
 * table. Socket discovery and transport belong to [Workbench].
 *
 * Client calls run through [Workbench.suspendRequest]: `build` maps Lua arguments to the companion request on the
 * server thread, the socket round trip runs off-thread, and `decode` turns the reply back into Lua values on the
 * server thread. Nothing blocks the server thread and no wrapper, function or userdata crosses the socket.
 */
class DevModule(private val host: Workbench) {
    private val homePort: Int? = System.getenv("PXDEV_GAME_PORT")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { it.toIntOrNull() ?: throw IllegalStateException("PXDEV_GAME_PORT must be an integer, got '$it'") }

    private val homeHost: String? = if (host.integrated) null else homePort?.let { LOOPBACK }

    private val clientHandles = HashMap<String, LuaValue>()
    private val serverHandles = HashMap<String, LuaValue>()

    fun build(): LuaTable {
        val dev = LuaTable()
        dev.rawset("clients", discoveryTable(SocketKind.COMPANION))
        dev.rawset("servers", discoveryTable(SocketKind.HOME))
        dev.rawset("capabilities", luaFunctionZero { authoritiesTable() })
        return dev
    }

    // ── discovery ──────────────────────────────────────────────────────

    /** `dev.clients`/`dev.servers`: a name resolves through the private socket namespace on every read. */
    private fun discoveryTable(kind: SocketKind): LuaTable {
        val table = LuaTable()
        val meta = LuaTable()
        meta.rawset("__index", luaFunction { _, key ->
            if (key.type() != LuaValue.TSTRING) {
                LuaValue.NIL
            } else {
                val name = key.tojstring()
                if (name in instanceNames(kind)) handle(kind, name) else LuaValue.NIL
            }
        })
        meta.rawset("__pairs", luaVarFunction { pairsOf(kind) })
        meta.rawset("__newindex", luaFunction { _, _ ->
            throw LuaError(if (kind == SocketKind.COMPANION) "dev.clients is read-only" else "dev.servers is read-only")
        })
        table.setmetatable(meta)
        return table
    }

    private fun instanceNames(kind: SocketKind): List<String> = names(host.instances(), kind)

    private fun names(refs: List<SocketRef>, kind: SocketKind): List<String> =
        refs.asSequence()
            .filter { it.kind == kind }
            .map { it.instance }
            .filter { kind != SocketKind.HOME || it != host.instance }
            .distinct()
            .toList()

    private fun handle(kind: SocketKind, name: String): LuaValue = when (kind) {
        SocketKind.COMPANION -> clientHandles.getOrPut(name) { clientHandle(name) }
        SocketKind.HOME -> serverHandles.getOrPut(name) { serverHandle(name) }
    }

    private fun pairsOf(kind: SocketKind): Varargs {
        val entries = instanceNames(kind).map { it to handle(kind, it) }
        val iterator = object : VarArgFunction() {
            private var index = 0

            override fun invoke(args: Varargs): Varargs {
                if (index >= entries.size) return LuaValue.NIL
                val (name, value) = entries[index++]
                return LuaValue.varargsOf(LuaValue.valueOf(name), value)
            }
        }
        return LuaValue.varargsOf(iterator, LuaValue.NIL, LuaValue.NIL)
    }

    private fun authoritiesTable(): LuaTable {
        val table = LuaTable()
        val home = LuaTable()
        home.rawset("instance", host.instance.toLua())
        home.rawset("integrated", host.integrated.toLua())
        home.rawset("state", "ready".toLua())
        home.rawset("host", homeHost?.toLua() ?: LuaValue.NIL)
        home.rawset("port", (homePort.takeUnless { host.integrated })?.toLua() ?: LuaValue.NIL)
        home.rawset("call", LuaValue.TRUE)
        table.rawset("home", home)
        val refs = host.instances()
        table.rawset("clients", namesTable(names(refs, SocketKind.COMPANION)))
        table.rawset("servers", namesTable(names(refs, SocketKind.HOME)))
        return table
    }

    private fun namesTable(names: List<String>): LuaTable {
        val table = LuaTable()
        for (name in names) table.rawset(name, LuaValue.TRUE)
        return table
    }

    // ── client handle ──────────────────────────────────────────────────

    private class Client(val name: String)

    private class Camera(val client: String)

    private fun clientHandle(name: String): LuaValue {
        val cameraMeta = cameraMeta(name)
        val built = metaTable<Client> {
            prop("name") { LuaValue.valueOf(this.name) }
            method("camera") { args ->
                val client = clientOf(args)
                if (client.name != name) throw LuaError("client handle mismatch")
                wrapObject(cameraMeta, "pxdev.camera", Camera(client.name))
            }
        }
        val meta = built.meta

        meta.rawset("status", host.suspendRequest(name, SocketKind.COMPANION, STATUS_TIMEOUT_MS,
            { _ -> op("status") },
            { reply, _ -> rawTable(reply.json, CLIENT_STATUS_KEYS) }))
        meta.rawset("capabilities", host.suspendRequest(name, SocketKind.COMPANION, STATUS_TIMEOUT_MS,
            { _ -> op("status") },
            { reply, _ -> capabilitiesTable(reply.json) }))
        meta.rawset("player", host.suspendRequest(name, SocketKind.COMPANION, STATUS_TIMEOUT_MS,
            { _ -> op("status") },
            { reply, _ -> homePlayer(name, reply.json) ?: LuaValue.NIL }))

        meta.rawset("observe", host.suspendRequest(name, SocketKind.COMPANION, CAPTURE_TIMEOUT_MS,
            { _ -> op("observe") },
            { reply, _ -> viewTable(name, reply) }))
        meta.rawset("look", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { args -> lookRequest(args) },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("move", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { args -> moveRequest(args) },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("use", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { _ -> action("use") },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("attack", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { _ -> action("attack") },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("scroll", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { args -> scrollRequest(args, name) },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("click", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { args -> clickRequest(args, name) },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("text", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { args -> textRequest(args, name) },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("key", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { args -> keyRequest(args, name) },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("command", host.suspendRequest(name, SocketKind.COMPANION, INPUT_TIMEOUT_MS,
            { args -> commandRequest(args) },
            { _, _ -> LuaValue.NONE }))
        meta.rawset("messages", host.suspendRequest(name, SocketKind.COMPANION, MESSAGES_TIMEOUT_MS,
            { args -> messagesRequest(args) },
            { reply, _ -> rawTable(reply.json, MESSAGE_REPLY_KEYS) }))

        return wrapObject(meta, "pxdev.client", Client(name))
    }

    private fun cameraMeta(clientName: String): LuaTable {
        val built = metaTable<Camera> {
            prop("client") { LuaValue.valueOf(this.client) }
        }
        val meta = built.meta
        meta.rawset("render", host.suspendRequest(clientName, SocketKind.COMPANION, CAPTURE_TIMEOUT_MS,
            { args -> renderRequest(args) },
            { reply, _ -> viewTable(clientName, reply) }))
        return meta
    }

    // ── server handle ──────────────────────────────────────────────────

    private class Server(val name: String)

    private fun serverHandle(name: String): LuaValue {
        val built = metaTable<Server> {
            prop("name") { LuaValue.valueOf(this.name) }
        }
        val meta = built.meta
        meta.rawset("status", host.suspendRequest(name, SocketKind.HOME, STATUS_TIMEOUT_MS,
            { _ -> op("status") },
            { reply, _ -> rawTable(reply.json, HOME_STATUS_KEYS) }))
        meta.rawset("call", host.suspendRequest(name, SocketKind.HOME, CALL_SOCKET_TIMEOUT_MS,
            { args -> callRequest(args) },
            { reply, _ -> callValues(reply) }))
        return wrapObject(meta, "pxdev.server", Server(name))
    }

    private fun callRequest(args: Varargs): JsonObject {
        val module = stringArg(args.arg(2), "server:call", "module")
        if (module.isEmpty()) throw LuaError("server:call: module must not be empty")
        val fn = stringArg(args.arg(3), "server:call", "fn")
        if (fn.isEmpty()) throw LuaError("server:call: fn must not be empty")
        return JsonObject().apply {
            addProperty("op", "call")
            addProperty("module", module)
            addProperty("fn", fn)
            add("args", WireValues.encodeArguments(args.subargs(4), "args"))
            addProperty("timeout_ms", CALL_REQUEST_TIMEOUT_MS)
            add("session_token", JsonNull.INSTANCE)
        }
    }

    private fun callValues(reply: RemoteReply): Varargs {
        val status = reply.json.str("status")
        if (status != null && status != "ok") {
            throw LuaError(reply.json.str("error") ?: "server call failed: $status")
        }
        val values = reply.json.get("values") ?: throw LuaError("server call reply has no values")
        if (!values.isJsonArray) throw LuaError("server call reply values must be an array")
        return WireValues.decodeValues(values.asJsonArray, reply.images, "values")
    }

    private fun clientOf(args: Varargs): Client =
        args.arg(1).unwrapOrNull<Client>() ?: throw LuaError("pxdev.client method called without a client handle")

    private fun cameraOf(args: Varargs): Camera =
        args.arg(1).unwrapOrNull<Camera>() ?: throw LuaError("pxdev.camera method called without a camera handle")

    /** The authoritative player, or null when the client is not on this home authority's world. */
    private fun homePlayer(clientName: String, status: JsonObject): LuaValue? {
        val state = status.str("state") ?: return null
        if (state != "in_world") return null
        val uuid = status.str("player_uuid")?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
        val clientIntegrated = status.flag("integrated") ?: false
        val onHome = if (clientIntegrated) {
            host.integrated && clientName == host.instance
        } else {
            val clientHost = status.str("host")
            !host.integrated &&
                homePort != null &&
                status.int("port") == homePort &&
                (clientHost == homeHost || (clientHost == "localhost" && homeHost == LOOPBACK))
        }
        if (!onHome) return null
        val player = host.server?.playerList?.getPlayer(uuid) ?: return null
        return PlayerWrap.wrap(player)
    }

    // ── companion requests ─────────────────────────────────────────────

    private fun op(name: String): JsonObject = JsonObject().apply { addProperty("op", name) }

    private fun action(name: String): JsonObject = op("act").apply { addProperty("action", name) }

    private fun lookRequest(args: Varargs): JsonObject {
        val options = optionsArg(args.arg(2), "client:look")
        rejectUnknown(options, "client:look", "yaw", "pitch")
        val yaw = numberOption(options, "yaw", "client:look")
        val pitch = numberOption(options, "pitch", "client:look")
        return action("look").apply {
            addProperty("yaw", yaw)
            addProperty("pitch", pitch)
        }
    }

    private fun moveRequest(args: Varargs): JsonObject {
        val direction = stringArg(args.arg(2), "client:move", "direction")
        val ticks = intArg(args.arg(3), "client:move", "ticks")
        return action("move").apply {
            addProperty("direction", direction)
            addProperty("ticks", ticks)
        }
    }

    private fun scrollRequest(args: Varargs, clientName: String): JsonObject {
        val steps = intArg(args.arg(2), "client:scroll", "steps")
        val request = action("scroll").apply { addProperty("steps", steps) }
        val view = args.arg(3)
        if (!view.isnil()) {
            request.addProperty("observation", observationId(view, clientName, "client:scroll"))
            request.addProperty("x", intArg(args.arg(4), "client:scroll", "x"))
            request.addProperty("y", intArg(args.arg(5), "client:scroll", "y"))
        } else if (!args.arg(4).isnil() || !args.arg(5).isnil()) {
            throw LuaError("client:scroll: pass view, x and y together")
        }
        return request
    }

    private fun clickRequest(args: Varargs, clientName: String): JsonObject {
        val request = action("click").apply {
            addProperty("observation", observationId(args.arg(2), clientName, "client:click"))
            addProperty("x", intArg(args.arg(3), "client:click", "x"))
            addProperty("y", intArg(args.arg(4), "client:click", "y"))
        }
        val button = args.arg(5)
        if (!button.isnil()) request.addProperty("button", stringArg(button, "client:click", "button"))
        return request
    }

    private fun textRequest(args: Varargs, clientName: String): JsonObject = action("text").apply {
        addProperty("observation", observationId(args.arg(2), clientName, "client:text"))
        addProperty("text", stringArg(args.arg(3), "client:text", "text"))
    }

    private fun keyRequest(args: Varargs, clientName: String): JsonObject = action("key").apply {
        addProperty("observation", observationId(args.arg(2), clientName, "client:key"))
        addProperty("key", stringArg(args.arg(3), "client:key", "key"))
    }

    private fun commandRequest(args: Varargs): JsonObject =
        action("command").apply { addProperty("text", stringArg(args.arg(2), "client:command", "text")) }

    private fun messagesRequest(args: Varargs): JsonObject = op("messages").apply {
        val after = args.arg(2)
        if (!after.isnil()) addProperty("after", stringArg(after, "client:messages", "after"))
    }

    private fun renderRequest(args: Varargs): JsonObject {
        cameraOf(args)
        val options = optionsArg(args.arg(2), "camera:render")
        rejectUnknown(options, "camera:render", "at", "look_at")
        val at = options.get("at")
        if (at.isnil()) throw LuaError("camera:render: option 'at' is required")
        val lookAt = options.get("look_at")
        if (lookAt.isnil()) throw LuaError("camera:render: option 'look_at' is required")
        return op("render").apply {
            add("at", vecJson(at, "at"))
            add("look_at", vecJson(lookAt, "look_at"))
        }
    }

    private fun observationId(view: LuaValue, clientName: String, fn: String): String {
        if (!view.istable()) throw LuaError("$fn: view expected, got ${view.typename()}")
        val table = view.checktable()
        val owner = table.get("client")
        if (owner.type() != LuaValue.TSTRING || owner.tojstring() != clientName) {
            throw LuaError("$fn: view belongs to another client; pass a view from client '$clientName'")
        }
        val id = table.get("observation_id")
        if (id.type() != LuaValue.TSTRING) throw LuaError("$fn: view is not a client observation")
        return id.tojstring()
    }

    // ── replies ────────────────────────────────────────────────────────

    private fun rawTable(json: JsonObject, keys: List<String>): LuaTable {
        val table = LuaTable()
        for (key in keys) json.get(key)?.let { table.rawset(key, WireValues.decode(it, path = key)) }
        return table
    }

    private fun capabilitiesTable(json: JsonObject): LuaTable {
        val state = json.str("state") ?: "title"
        val ready = json.flag("ready") ?: false
        val inWorld = state == "in_world"
        val screenOpen = json.str("screen") != null
        val table = LuaTable()
        table.rawset("status", rawTable(json, CLIENT_STATUS_KEYS))
        table.rawset("input", inWorld.toLua())
        table.rawset("observe", (inWorld && ready).toLua())
        table.rawset("camera", (inWorld && ready && !screenOpen).toLua())
        table.rawset("messages", inWorld.toLua())

        val controls = LuaTable()
        controls.rawset("look", inWorld.toLua())
        controls.rawset("move", (inWorld && !screenOpen).toLua())
        controls.rawset("use", (inWorld && !screenOpen).toLua())
        controls.rawset("attack", (inWorld && !screenOpen).toLua())
        controls.rawset("scroll", inWorld.toLua())
        controls.rawset("click", (inWorld && screenOpen).toLua())
        controls.rawset("text", (inWorld && screenOpen).toLua())
        controls.rawset("key", (inWorld && screenOpen).toLua())
        controls.rawset("command", inWorld.toLua())
        table.rawset("controls", controls)

        val observation = LuaTable()
        for (key in OBSERVATION_FEATURES) observation.rawset(key, (inWorld && ready).toLua())
        table.rawset("observation", observation)
        return table
    }

    private fun viewTable(clientName: String, reply: RemoteReply): LuaTable {
        val json = reply.json
        val id = json.str("observation_id")
            ?: throw LuaError("client '$clientName': capture returned no observation")
        val bytes = reply.images.firstOrNull()
            ?: throw LuaError("client '$clientName': capture returned no image")
        val table = LuaTable()
        table.rawset("client", clientName.toLua())
        table.rawset("observation_id", id.toLua())
        table.rawset("image", WireImage(bytes, IMAGE_MIME).toLua())

        val state = json.get("state")?.takeIf { it.isJsonObject }?.asJsonObject ?: return table
        for ((source, target) in STATE_FIELDS) {
            val value = state.get(source)
            if (value != null && !value.isJsonNull) {
                table.rawset(target, WireValues.decode(value, path = "state.$source"))
            }
        }
        val image = state.get("image")?.takeIf { it.isJsonObject }?.asJsonObject ?: return table
        val framebuffer = LuaTable()
        image.get("framebuffer_width")?.let {
            framebuffer.rawset("width", WireValues.decode(it, path = "state.image.framebuffer_width"))
        }
        image.get("framebuffer_height")?.let {
            framebuffer.rawset("height", WireValues.decode(it, path = "state.image.framebuffer_height"))
        }
        table.rawset("framebuffer", framebuffer)
        val gui = LuaTable()
        image.get("gui_width")?.let { gui.rawset("width", WireValues.decode(it, path = "state.image.gui_width")) }
        image.get("gui_height")?.let { gui.rawset("height", WireValues.decode(it, path = "state.image.gui_height")) }
        image.get("gui_scale")?.let { gui.rawset("scale", WireValues.decode(it, path = "state.image.gui_scale")) }
        table.rawset("gui", gui)
        return table
    }

    // ── Lua argument helpers ───────────────────────────────────────────

    private fun optionsArg(value: LuaValue, fn: String): LuaTable {
        if (!value.istable()) throw LuaError("$fn: options must be a table, got ${value.typename()}")
        return value.checktable()
    }

    private fun rejectUnknown(table: LuaTable, fn: String, vararg known: String) {
        var key: LuaValue = LuaValue.NIL
        while (true) {
            val next = table.next(key)
            key = next.arg1()
            if (key.isnil()) break
            val name = key.tojstring()
            if (name !in known) throw LuaError("$fn: unknown option '$name' (known: ${known.joinToString()})")
        }
    }

    private fun numberOption(table: LuaTable, key: String, fn: String): Double {
        val value = table.get(key)
        if (value.type() != LuaValue.TNUMBER) {
            throw LuaError("$fn: option '$key' must be a number, got ${value.typename()}")
        }
        val number = value.todouble()
        if (!number.isFinite()) throw LuaError("$fn: option '$key' must be finite")
        return number
    }

    private fun stringArg(value: LuaValue, fn: String, arg: String): String {
        if (value.type() != LuaValue.TSTRING) throw LuaError("$fn: $arg must be a string, got ${value.typename()}")
        return value.tojstring()
    }

    private fun intArg(value: LuaValue, fn: String, arg: String): Int {
        if (value.type() != LuaValue.TNUMBER) throw LuaError("$fn: $arg must be an integer, got ${value.typename()}")
        val number = value.todouble()
        if (!number.isFinite() || number != Math.rint(number) || number < Int.MIN_VALUE || number > Int.MAX_VALUE) {
            throw LuaError("$fn: $arg must be an integer")
        }
        return number.toInt()
    }

    private fun vecJson(value: LuaValue, arg: String): JsonObject {
        val vec = try {
            value.toVec3d()
        } catch (_: LuaError) {
            throw LuaError("bad argument '$arg': vec expected ({x=, y=, z=} or {x, y, z}), got ${value.typename()}")
        }
        return JsonObject().apply {
            addProperty("x", vec.x)
            addProperty("y", vec.y)
            addProperty("z", vec.z)
        }
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val STATUS_TIMEOUT_MS = 5_000L
        const val INPUT_TIMEOUT_MS = 15_000L
        const val CAPTURE_TIMEOUT_MS = 20_000L
        const val MESSAGES_TIMEOUT_MS = 10_000L
        const val CALL_REQUEST_TIMEOUT_MS = 30_000L
        const val CALL_SOCKET_TIMEOUT_MS = CALL_REQUEST_TIMEOUT_MS + 5_000L
        const val IMAGE_MIME = "image/png"

        val CLIENT_STATUS_KEYS = listOf(
            "client", "target", "ready", "state", "host", "port", "integrated", "player_uuid", "dimension", "screen",
        )
        val HOME_STATUS_KEYS = listOf(
            "instance", "state", "integrated", "host", "port", "player_uuid", "dimension", "session_token",
        )
        val MESSAGE_REPLY_KEYS = listOf("messages", "next_cursor", "gap")
        val OBSERVATION_FEATURES = listOf("image", "pose", "crosshair", "screen", "gui")
        val STATE_FIELDS = listOf(
            "connected" to "connected",
            "endpoint" to "endpoint",
            "player" to "pose",
            "crosshair" to "crosshair",
            "screen" to "screen",
            "view" to "camera",
        )
    }
}

private fun JsonObject.str(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(key: String): Int? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

private fun JsonObject.flag(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
