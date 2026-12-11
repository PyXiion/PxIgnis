package ru.pyxiion.ignis

import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * `core:dialog` for a connection that has no player yet: selection during `player.connect`,
 * first-selection-wins, and the outcomes of the server-side click entry (`_connectClick`).
 */
class ConnectDialogLuaTest {
    private val state: LuaState = JsePlatform.standardState()

    @BeforeTest
    fun setup() {
        run(
            """
            handlers, warnings = {}, {}
            mc = {
                on = function(name, fn) handlers[name] = fn end,
                warn = function(ctx, text) warnings[#warnings + 1] = text end,
            }
            function newConn(uuid)
                local c = { __pxrp_type = "connection", uuid = uuid, name = "C" .. uuid, locale = "en_us",
                    data = {}, kicked = nil }
                function c:kick(reason)
                    self.kicked = reason or "Kicked"
                    rawset(self, "__pxrp_disconnected", true)
                end
                return c
            end
            function pickDialog(conn, spec)
                assert(dialog.show(conn, spec) == true)
                return dialog._connectSelected(conn)
            end
            function clickBtn(conn, json, n, payload)
                return dialog._connectClick(conn, json.actions[n].action.id, payload)
            end
            """.trimIndent()
        )
        val source = javaClass.getResource("/dialog.lua")!!.readText()
        state.globals.set("dialog", state.load(source, "dialog.lua").call())
    }

    private fun run(chunk: String): LuaValue = state.load(chunk, "t").call()

    @Test
    fun `the first selection wins and selecting twice is refused`() {
        run(
            """
            local c = newConn("u1")
            assert(dialog.show(c, { title = "first", buttons = { dialog.button("a", function() end) } }))
            assert(dialog.show(c, { title = "second", buttons = { dialog.button("b", function() end) } }) == false)
            local first = dialog._connectSelected(c)
            assert(first.title == "first")
            assert(dialog.show(c, { title = "second", buttons = { dialog.button("b", function() end) } }) == false,
                "an active gate does not select again outside a callback")
            assert(clickBtn(c, first, 1) == "resume")
            """.trimIndent()
        )
    }

    @Test
    fun `no selection ends the gate and a late selection is refused`() {
        run(
            """
            local c = newConn("u1")
            assert(dialog._connectSelected(c) == nil)
            assert(dialog.show(c, { title = "late", buttons = { dialog.button("a", function() end) } }) == false)
            assert(dialog._connectClick(c, "pxignis:d/00/1", nil) == "keep")
            """.trimIndent()
        )
    }

    @Test
    fun `a successful click resumes once and a duplicate cannot resume again`() {
        run(
            """
            local c, got = newConn("u1"), nil
            local json = pickDialog(c, {
                title = "t",
                inputs = { dialog.text("intro", "Intro", { max = 5 }) },
                buttons = { dialog.button("go", function(conn, v) got = { conn = conn, v = v } end) },
            })
            assert(dialog._connectClick(c, json.actions[1].action.id, { intro = "hi" }) == "resume")
            assert(got.conn == c and got.v.intro == "hi")
            assert(dialog._connectClick(c, json.actions[1].action.id, { intro = "hi" }) == "keep", "duplicate")
            """.trimIndent()
        )
    }

    @Test
    fun `keep clicks repeat and a handler can show the follow-up`() {
        run(
            """
            local c, calls = newConn("u1"), 0
            local json = pickDialog(c, { title = "t", buttons = {
                dialog.button("k", function() calls = calls + 1 end, { after = "keep" }),
                dialog.button("n", function(conn)
                    assert(dialog.show(conn, { title = "next", buttons = { dialog.button("ok", function() end) } }) == true)
                    assert(dialog.show(conn, { title = "again", buttons = { dialog.button("ok", function() end) } }) == false,
                        "one follow-up per click")
                end),
            } })
            assert(clickBtn(c, json, 1) == "keep")
            assert(clickBtn(c, json, 1) == "keep" and calls == 2)
            local outcome, nextJson = dialog._connectClick(c, json.actions[2].action.id, nil)
            assert(outcome == "followup" and nextJson.title == "next")
            assert(clickBtn(c, json, 1) == "keep", "the old token is stale")
            assert(dialog._connectClick(c, nextJson.actions[1].action.id, nil) == "resume")
            """.trimIndent()
        )
    }

    @Test
    fun `a malformed reply cannot finish the gate`() {
        run(
            """
            local c, calls = newConn("u1"), 0
            local json = pickDialog(c, { title = "t",
                inputs = { dialog.text("t", "T", { max = 3 }) },
                buttons = { dialog.button("go", function() calls = calls + 1 end, { after = "close" }) } })
            assert(json.after_action == "none", "the client must wait for server validation to close")
            assert(dialog._connectClick(c, json.actions[1].action.id, { t = "toolong" }) == "keep")
            assert(calls == 0 and #warnings == 1)
            assert(dialog._connectClick(c, json.actions[1].action.id, { t = "ok" }) == "resume" and calls == 1)
            """.trimIndent()
        )
    }

    @Test
    fun `escape and a failing button disconnect through the outcome`() {
        run(
            """
            local c, reasons = newConn("u1"), {}
            local json = pickDialog(c, { title = "t", onClose = function(_, r) reasons[#reasons + 1] = r end,
                buttons = { dialog.button("a", function() error("boom") end) } })
            local outcome, detail = dialog._connectClick(c, json.actions[1].action.id, nil)
            assert(outcome == "error" and tostring(detail):find("boom"), detail)
            assert(dialog.show(c, { title = "x", buttons = { dialog.button("a", function() end) } }) == false)

            local c2 = newConn("u2")
            local json2 = pickDialog(c2, { title = "t", onClose = function(_, r) reasons[#reasons + 1] = r end,
                buttons = { dialog.button("a", function() end) } })
            local outcome2, reason2 = dialog._connectClick(c2, json2.exit_action.action.id, nil)
            assert(outcome2 == "disconnect" and reason2 == "Dialog closed.")
            assert(table.concat(reasons, ",") == "escape", "an errored button runs no onClose, escape does")
            """.trimIndent()
        )
    }

    @Test
    fun `kicking inside a callback ends the gate`() {
        run(
            """
            local c = newConn("u1")
            local json = pickDialog(c, { title = "t", buttons = {
                dialog.button("no", function(conn) conn:kick("Rejected.") end, { after = "keep" }) } })
            assert(clickBtn(c, json, 1) == "keep")
            assert(c.kicked == "Rejected.")
            assert(dialog.show(c, { title = "x", buttons = { dialog.button("a", function() end) } }) == false)
            """.trimIndent()
        )
    }

    @Test
    fun `a connection dialog needs a server button and no command buttons`() {
        run(
            """
            local c = newConn("u1")
            assert(not pcall(dialog.show, c, { title = "t" }))
            assert(not pcall(dialog.show, c, { title = "t", buttons = { dialog.link("l", "https://x.y") } }))
            assert(not pcall(dialog.show, c, { title = "t", buttons = {
                dialog.button("a", function() end), dialog.command("c", "say hi") } }))
            assert(dialog.show(c, { title = "t", buttons = { dialog.button("a", function() end) } }) == true,
                "a refused spec leaves the connection selectable")
            assert(not pcall(dialog.close, c))
            """.trimIndent()
        )
    }

    @Test
    fun `state is per connection object, not per UUID`() {
        run(
            """
            local a, b = newConn("same"), newConn("same")
            local jsonA = pickDialog(a, { title = "A", buttons = { dialog.button("a", function() end) } })
            local jsonB = pickDialog(b, { title = "B", buttons = { dialog.button("b", function() end) } })
            assert(jsonA ~= jsonB)
            assert(dialog._connectClick(b, jsonA.actions[1].action.id, nil) == "keep", "A's screen does nothing on B")
            assert(clickBtn(a, jsonA, 1) == "resume")
            assert(clickBtn(b, jsonB, 1) == "resume", "B is unaffected by A's click")

            local c = newConn("same")
            assert(dialog._connectClick(c, jsonA.actions[1].action.id, nil) == "keep", "a reconnect cannot reuse A's screen")
            local jsonC = pickDialog(c, { title = "C", buttons = { dialog.button("c", function() end) } })
            assert(clickBtn(c, jsonC, 1) == "resume")
            """.trimIndent()
        )
    }

    @Test
    fun `reload kicks a held connection`() {
        run(
            """
            local c, reasons = newConn("u1"), {}
            pickDialog(c, { title = "t", onClose = function(_, r) reasons[#reasons + 1] = r end,
                buttons = { dialog.button("a", function() end) } })
            handlers["uninit"]()
            assert(c.kicked == "Server reloading.")
            assert(table.concat(reasons, ",") == "reload")
            """.trimIndent()
        )
    }

    @Test
    fun `a single button without escape is a notice that still resumes`() {
        run(
            """
            local c, calls = newConn("u1"), 0
            local json = pickDialog(c, { title = "t", canEscape = false,
                buttons = { dialog.button("only", function() calls = calls + 1 end) } })
            assert(json.type == "minecraft:notice" and json.exit_action == nil)
            assert(dialog._connectClick(c, json.action.action.id, nil) == "resume" and calls == 1)
            """.trimIndent()
        )
    }
}
