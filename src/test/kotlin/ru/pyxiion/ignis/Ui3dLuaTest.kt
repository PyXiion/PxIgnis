package ru.pyxiion.ignis

import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.ignis.api.MetaTableRegistry
import ru.pyxiion.ignis.api.initQuatMeta
import ru.pyxiion.ignis.api.initSpringMeta
import ru.pyxiion.ignis.api.initVecMeta
import ru.pyxiion.ignis.api.installMathExt
import ru.pyxiion.ignis.sandbox.Vfs
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** `core:ui3d` against a fake `world:display`, `mc` scheduler and players: layout, ray mapping, hit-test, bindings. */
class Ui3dLuaTest {
    private val state: LuaState = JsePlatform.standardState()

    private fun resource(name: String): String = javaClass.getResource(name)!!.readText()

    @BeforeTest
    fun setup() {
        run(
            """
            mc = { tasks = {}, n = 0, now = 0, players = {}, handlers = {}, ons = 0 }
            function mc.schedule(d, cb) mc.n = mc.n + 1; mc.tasks[mc.n] = { at = mc.now + d, cb = cb }; return mc.n end
            function mc.scheduleRepeating(d, i, cb)
                mc.n = mc.n + 1; mc.tasks[mc.n] = { at = mc.now + d, every = i, cb = cb }; return mc.n
            end
            function mc.cancelTask(id) if mc.tasks[id] then mc.tasks[id].dead = true end end
            function mc.on(name, fn) mc.ons = mc.ons + 1; mc.handlers[name] = fn; return mc.ons end
            function tick(n)
                for _ = 1, n or 1 do
                    mc.now = mc.now + 1
                    for id = 1, mc.n do
                        local t = mc.tasks[id]
                        if t and not t.dead and t.at <= mc.now then
                            if t.every then t.at = mc.now + t.every else t.dead = true end
                            t.cb()
                        end
                    end
                end
            end
            function liveTasks() local c = 0; for _, t in pairs(mc.tasks) do if not t.dead then c = c + 1 end end; return c end

            Core = {}
            Core.__index = Core
            function Core:set(p) self.sets = self.sets + 1; for k, v in pairs(p) do self.props[k] = v end end
            function Core:moveTo(pos) self.pos = pos end
            function Core:attach() end
            function Core:detach() end
            function Core:show(p) self.shownTo[p.uuid] = true end
            function Core:hide(p) self.shownTo[p.uuid] = nil end
            function Core:remove() self.valid = false end
            function Core:onClick(fn) self.click = fn end
            function Core:onAttack(fn) self.attack = fn end

            cores = {}
            sounds = {}
            rayResult = nil
            world = {
                name = "overworld",
                display = function(_, kind, pos, props)
                    local c = setmetatable({ kind = kind, pos = pos, props = {}, sets = 0, valid = true, shownTo = {} }, Core)
                    for k, v in pairs(props or {}) do c.props[k] = v end
                    cores[#cores + 1] = c
                    return c
                end,
                raycast = function() return rayResult end,
                playSound = function(_, id, pos, volume, pitch)
                    sounds[#sounds + 1] = { who = "world", id = id, pos = pos, volume = volume, pitch = pitch }
                end,
            }
            function mc.world() return world end

            function eq(a, b, what) assert(a == b, (what or "") .. ": expected " .. tostring(b) .. ", got " .. tostring(a)) end
            function near(a, b, what) assert(math.abs(a - b) < 1e-6, (what or "") .. ": expected " .. tostring(b) .. ", got " .. tostring(a)) end
            function totalSets() local c = 0; for _, k in ipairs(cores) do c = c + k.sets end; return c end
            function liveCores() local c = 0; for _, k in ipairs(cores) do if k.valid then c = c + 1 end end; return c end
            function withBackground(argb)
                local c = 0
                for _, k in ipairs(cores) do if k.valid and k.kind == "text" and k.props.background == argb and (k.props.viewers ~= "manual" or next(k.shownTo)) then c = c + 1 end end
                return c
            end
            function shield() for i = #cores, 1, -1 do local k = cores[i]; if k.kind == "interaction" and k.valid then return k end end end
            function player(x, y, z, dx, dy, dz)
                return { uuid = "p" .. x, playSound = function(self, id, volume, pitch) sounds[#sounds + 1] = { who = self.uuid, id = id, volume = volume, pitch = pitch } end, eyePos = { x = x, y = y, z = z }, dir = { x = dx, y = dy, z = dz }, pos = { x = x, y = y - 1.6, z = z } }
            end
            -- the held-slot handler the ui3d module registered, fed a fake event; true when it cancelled the change
            function wheel(from, to, pl)
                local e = { player = pl, from = from, to = to, cancelled = false }
                function e:cancel() self.cancelled = true end
                mc.handlers["player.held_slot"](e)
                return e.cancelled
            end
            -- points the view ray of `pl` at the middle of widget `id` of panel `p` (a south-facing panel at z = 0)
            function aimAt(p, id, pl)
                local f = (p.perPlayer and p.instances[pl.uuid] or p.instances.shared).frame
                local r = p:get(id, pl).rect
                pl.eyePos = { x = r.x + r.w / 2 - f.w / 2, y = 64 + f.h / 2 - (r.y + r.h / 2), z = 3 }
            end
            """.trimIndent()
        )
        initVecMeta(MetaTableRegistry.VEC)
        initQuatMeta(MetaTableRegistry.QUAT)
        initSpringMeta(MetaTableRegistry.SPRING)
        installMathExt(state.globals)
        val mods = mapOf("core:display" to "/display.lua", "core:format" to "/format.lua")
        val loaded = LuaValue.tableOf()
        state.globals.set("package_loaded", loaded)
        loaded.set("core:ref", RefLib { what, text -> throw AssertionError("$what: $text") }.module)
        run("function require(n) return package_loaded[n] end")
        for ((name, res) in mods) loaded.set(name, state.load(resource(res), res.drop(1)).call())
        // the ui3d parts and the public module, through the registry scripts use, in dependency order
        val vfs = Vfs(emptyList())
        for (name in listOf("ui3d.scroll", "ui3d.geometry", "ui3d.theme", "ui3d.widgets", "ui3d.nodes", "ui3d.dsl", "ui3d.panel", "ui3d")) {
            val m = vfs.resolveCore(name)!!
            loaded.set("core:$name", state.load(String(m.content, Charsets.UTF_8), m.sourceName).call())
        }
        run("ref, ui = package_loaded['core:ref'], package_loaded['core:ui3d']")
    }

    private fun run(chunk: String): LuaValue = state.load(chunk, "t").call()

    @Test
    fun `layout stacks, gaps, pads and distributes grow space`() {
        run(
            """
            local function box(w, h, grow) return { kind = "box", p = { w = w, h = h, grow = grow }, children = {} } end
            local function node(kind, p, kids) return { kind = kind, p = p, children = kids } end

            -- col: natural size, gap and pad
            local a, b = box(1, 0.5), box(2, 0.25)
            local col = node("col", { gap = 0.1, pad = 0.2 }, { a, b })
            local w, h = ui.layout(col)
            near(w, 2.4); near(h, 0.5 + 0.25 + 0.1 + 0.4)
            near(a.rect.x, 0.2); near(a.rect.y, 0.2); near(b.rect.y, 0.2 + 0.5 + 0.1)
            near(a.rect.w, 1, "fixed width"); near(b.rect.w, 2.0)

            -- row with grow shares the free space by weight
            local x, y, z = box(1, 1), box(0, 1, 1), box(0, 1, 3)
            local row = node("row", { gap = 0.5 }, { x, y, z })
            ui.layout(row, 10, 1)
            near(y.rect.x, 1.5); near(y.rect.w, 2); near(z.rect.x, 4.0); near(z.rect.w, 6)
            eq(z.rect.h, 1)

            -- align
            local c = box(1, 1)
            local centered = node("col", { align = "center" }, { c, box(3, 1) })
            ui.layout(centered)
            near(c.rect.x, 1)
            local e = box(1, 1)
            ui.layout(node("col", { align = "end" }, { e, box(3, 1) }))
            near(e.rect.x, 2)

            -- stack layers share the rectangle; nested dynamic children are flattened into the parent
            local s1, s2 = box(nil, nil), box(nil, nil)
            ui.layout(node("stack", {}, { s1, s2 }), 4, 4)
            near(s1.rect.w, 4); near(s2.rect.h, 4)
            local d1, d2 = box(1, 1), box(1, 1)
            local dyn = { kind = "each", dyn = true, p = {}, children = { d1, d2 } }
            local r = node("row", {}, { box(1, 1), dyn })
            local rw = ui.layout(r)
            near(rw, 3); near(d2.rect.x, 2)
            """.trimIndent()
        )
    }

    @Test
    fun `ray to panel local coordinates for every facing`() {
        run(
            """
            -- north: the front faces -Z, the viewer stands at -Z looking +Z, their right is -X
            local f = ui.frame({ x = 0, y = 64, z = 0 }, "north", 2, 1)
            local x, y, t = ui.project(f, { x = 0.5, y = 64.25, z = -3 }, { x = 0, y = 0, z = 1 }, 8)
            near(x, 0.5, "north x"); near(y, 0.25, "north y"); near(t, 3, "north t")
            -- top-left of the panel is at the viewer's left/top
            x, y = ui.project(f, { x = 0.99, y = 64.49, z = -2 }, { x = 0, y = 0, z = 1 })
            near(x, 0.01); near(y, 0.01)
            assert(ui.project(f, { x = 0, y = 64, z = 3 }, { x = 0, y = 0, z = -1 }) == nil, "back side")
            assert(ui.project(f, { x = 1.5, y = 64, z = -3 }, { x = 0, y = 0, z = 1 }) == nil, "outside")
            assert(ui.project(f, { x = 0, y = 64, z = -3 }, { x = 1, y = 0, z = 0 }) == nil, "parallel")
            assert(ui.project(f, { x = 0, y = 64, z = -9 }, { x = 0, y = 0, z = 1 }, 8) == nil, "range")
            assert(ui.project(f, { x = 0, y = 64, z = 3 }, { x = 0, y = 0, z = 1 }) == nil, "behind the eye")

            local e = ui.frame({ x = 0, y = 64, z = 0 }, "east", 2, 1)
            x, y = ui.project(e, { x = 3, y = 64, z = 0.5 }, { x = -1, y = 0, z = 0 })
            near(x, 0.5, "east x")
            local s = ui.frame({ x = 0, y = 64, z = 0 }, "south", 2, 1)
            x = ui.project(s, { x = 0.5, y = 64, z = 3 }, { x = 0, y = 0, z = -1 })
            near(x, 1.5, "south x")
            local w = ui.frame({ x = 0, y = 64, z = 0 }, "west", 2, 1)
            x = ui.project(w, { x = -3, y = 64, z = 0.5 }, { x = 1, y = 0, z = 0 })
            near(x, 1.5, "west x")

            -- oblique ray
            x, y, t = ui.project(s, { x = -2, y = 64, z = 2 }, { x = math.sqrt(0.5), y = 0, z = -math.sqrt(0.5) })
            near(x, 1, "oblique x"); near(t, 2 * math.sqrt(2), "oblique t") -- hits (0, 64, 0)
            """.trimIndent()
        )
    }

    @Test
    fun `hit-test picks the topmost interactive node`() {
        run(
            """
            local function btn(w, h) return { kind = "button", interactive = true, p = { w = w, h = h }, children = {} } end
            local lbl = { kind = "text", p = { w = 1, h = 1 }, children = {} }
            local b1, b2 = btn(1, 1), btn(1, 1)
            local row = { kind = "row", p = { gap = 1 }, children = { b1, lbl, b2 } }
            ui.layout(row)
            eq(ui.hit(row, 0.5, 0.5), b1)
            eq(ui.hit(row, 2.5, 0.5), nil, "label is not interactive")
            eq(ui.hit(row, 4.5, 0.5), b2)
            eq(ui.hit(row, 1.5, 0.5), nil, "gap")
            eq(ui.hit(row, 9, 9), nil)
            -- stack: the later layer wins
            local below, above = btn(1, 1), btn(1, 1)
            local st = { kind = "stack", p = {}, children = { below, above } }
            ui.layout(st, 2, 2)
            eq(ui.hit(st, 1, 1), above)
            """.trimIndent()
        )
    }

    @Test
    fun `styles merge theme overrides per state`() {
        run(
            """
            local th = ui.theme({ danger = { bg = 0xFF111111, hover = { scale = 2 } }, custom = { fg = 5 } })
            local base = ui.resolveStyle(th, "danger", nil)
            eq(base.bg, 0xFF111111); eq(base.fg, 0xFFFFFFFF)
            local hov = ui.resolveStyle(th, "danger", "hover")
            eq(hov.scale, 2); eq(hov.bg, 0xFFB02A2A, "inherited hover bg")
            eq(ui.resolveStyle(th, "custom", "press").fg, 5)
            eq(ui.resolveStyle(ui.theme(), "button", "disabled").fg, 0xFF808080)
            """.trimIndent()
        )
    }

    @Test
    fun `style binds like other props, a name, a Ref or a function picks the theme style`() {
        run(
            """
            local skin, tint = ref.new("gold"), ref.new("danger")
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 3, world = world,
                    theme = { gold = { bg = 0xFFCC9900, fg = 0xFF000000 } } } {
                ui.row { gap = 0.1,
                    ui.button { id = "a", "A", style = skin },
                    ui.button { id = "b", "B", style = function() return tint:get() end },
                    ui.button { id = "c", "C" },
                },
            }
            eq(p:get("a").p.style, "gold"); eq(p:get("b").p.style, "danger")
            eq(withBackground(0xFFCC9900), 1, "a Ref names the style")
            eq(withBackground(0xFF8B2020), 1, "a function names the style")
            eq(withBackground(0xFF3A3A3A), 1, "no style: the kind's style")
            skin:set("danger")
            eq(withBackground(0xFF8B2020), 2, "the Ref change restyles a")
            tint:set("gold")
            eq(withBackground(0xFFCC9900), 1, "the function change restyles b")
            eq(withBackground(0xFF8B2020), 1)
            p:get("c"):set { style = "gold" }
            eq(withBackground(0xFFCC9900), 2, "set restyles c")
            p:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `an unknown style name is a script error when it binds or is set`() {
        run(
            """
            local function panelWith(style)
                return ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                    ui.button { id = "a", "A", style = style },
                }
            end
            local ok, err = pcall(panelWith, "nope")
            assert(not ok and err == "ui3d: unknown style 'nope'", tostring(err))
            ok, err = pcall(panelWith, "icons")
            assert(not ok and err == "ui3d: unknown style 'icons'", "the icon table is not a style: " .. tostring(err))
            local p = panelWith(nil)
            ok, err = pcall(function() p:get("a"):set { style = "nope" } end)
            assert(not ok and err == "ui3d: unknown style 'nope'", tostring(err))
            eq(p:get("a").p.style, nil, "a rejected change keeps the style")
            p:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `a Ref that becomes an unknown style is reported and the widget keeps its style`() {
        run(
            """
            skin = ref.new("gold")
            p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world,
                    theme = { gold = { bg = 0xFFCC9900, fg = 0xFF000000 } } } {
                ui.button { id = "a", "A", style = skin },
            }
            """.trimIndent()
        )
        // setup's RefLib reports a failed watcher by throwing
        val e = assertFailsWith<AssertionError> { run("skin:set('nope')") }
        assertTrue(e.message!!.contains("ui3d: unknown style 'nope'"), e.message)
        run("eq(p:get('a').p.style, 'gold', 'a rejected change keeps the style')")
    }

    private val demo = """
        local score = ref.new(0)
        local clicks, last = 0, nil
        local p = ui.panel { at = { x = 0, y = 64, z = 0 }, facing = "north", width = 3, world = world } {
            ui.col { gap = 0.05, pad = 0.1,
                ui.text { id = "title", function() return "Score: " .. score:get() end },
                ui.button { id = "go", "+1", onClick = function(pl) clicks = clicks + 1; last = pl end,
                            disabled = function() return score:get() >= 10 end },
            },
        }
        local viewer = player(0, 64, -3, 0, 0, 1)
        mc.players[1] = viewer
    """.trimIndent() + "\n"

    @Test
    fun `input and hover share world and line of sight and expose measured positions`() {
        run(
            """
            local calls = {}
            local panel = ui.panel {
                at = { x = 0, y = 64, z = 0 }, width = 2, height = 1,
                world = world, facing = "south", reach = 4,
            } { ui.button { "Port", id = "slot", w = 2, h = 1,
                onClick = function(p, e) calls[#calls + 1] = { p, e } end } }
            local a = player(0.2, 64.1, 3, 0, 0, -2)
            a.world = world
            mc.players = { a }
            local click = shield()
            rayResult = { hit = { x = 0.2, y = 64.1, z = 1 } }
            click.click(a, "main")
            click.attack(a)
            tick(1)
            eq(#calls, 0, "block in front rejects click and attack")
            eq(withBackground(0xFF565656), 0, "hover also rejected")

            rayResult = { hit = { x = 0.2, y = 64.1, z = -0.2 } }
            click.click(a, "off"); eq(#calls, 0)
            click.click(a, "main")
            click.attack(a)
            eq(#calls, 2)
            local use, attack = calls[1][2], calls[2][2]
            eq(calls[1][1], a, "legacy first argument")
            eq(use.action, "use"); eq(use.hand, "main")
            eq(attack.action, "attack"); eq(attack.hand, nil)
            near(use.hit.x, 0.2); near(use.hit.y, 64.1); near(use.hit.z, 0)
            near(use.x, 1.2); near(use.y, 0.4); near(use.distance, 3)

            rayResult = nil
            a.eyePos.z = 6
            click.click(a, "main"); eq(#calls, 2, "reach uses blocks even for an unnormalised direction")
            a.eyePos.z = -3; a.dir.z = 1
            click.attack(a); eq(#calls, 2, "back side rejected")
            a.eyePos.z = 3; a.dir.z = -1
            a.world = { name = world.name }; world.players = {}
            click.click(a, "main"); eq(#calls, 2, "same path in another namespace")
            world.players = { a }
            click.click(a, "main"); eq(#calls, 3, "matching live world membership")
            panel:remove()
            click.attack(a); eq(#calls, 3, "stale shield ignored")
            """.trimIndent()
        )
    }

    @Test
    fun `private frame snapshots and allowed input guard before a toggle changes`() {
        run(
            """
            local a = player(0, 64, 3, 0, 0, -1)
            local outsider = player(0.1, 64, 3, 0, 0, -1)
            a.world, outsider.world = world, world
            mc.players = { a }
            local flag, event = ref.new(false), nil
            local panel = ui.panel { at = { x = 0, y = 64, z = 0 }, world = world, input = "use" } (function()
                return ui.toggle { id = "port", w = 1.1, h = 0.44, value = flag,
                    onChange = function(value, p, e)
                        assert(value and p == a)
                        event = e
                    end }
            end)
            local click = shield()
            click.click(outsider, "main"); eq(flag:get(), false, "wrong private viewer")
            click.attack(a); eq(flag:get(), false, "excluded attack cannot flip the ref")
            click.click(a, "main"); eq(flag:get(), true); eq(event.action, "use")
            eq(panel:frame(outsider), nil)
            local frame = panel:frame(a)
            local r = panel:get("port", a).rect
            near(frame.w, 1.1); near(frame.h, 0.44)
            local o = ui.offset(frame, r.x + r.w / 2 - frame.w / 2,
                frame.h / 2 - (r.y + r.h / 2), 0.03)
            near(o.x, 0); near(o.y, 0); near(o.z, 0.03)
            frame.w, frame.o.y = 99, 0
            near(panel:frame(a).w, 1.1); near(panel:frame(a).o.y, 64)
            panel:get("port", a):set { w = 1.4 }
            near(panel:frame(a).w, 1.4)
            panel:remove()
            eq(panel:frame(a), nil); eq(panel:get("port", a), nil)

            local calls = 0
            local q = ui.panel { at = { x = 0, y = 64, z = 0 }, world = world, input = "attack" } {
                ui.button { "Hit", onClick = function(p, e) calls = calls + 1; eq(e.action, "attack") end },
            }
            shield().click(a, "main"); eq(calls, 0)
            shield().attack(a); eq(calls, 1)
            local ok = pcall(ui.panel, { at = q.at, input = "banana" })
            eq(ok, false)
            """.trimIndent()
        )
    }

    @Test
    fun `hover needs a plane hit and no block in between, click goes through the shield`() {
        run(
            demo + """
            eq(withBackground(0xFF3A3A3A), 1, "idle button")
            tick(1)
            eq(withBackground(0xFF565656), 1, "hovered")
            -- a block between the eye and the panel cancels the hover
            rayResult = { hit = { x = 0, y = 64, z = -1 } }
            tick(1)
            eq(withBackground(0xFF3A3A3A), 1, "occluded")
            -- a block behind the panel plane does not
            rayResult = { hit = { x = 0, y = 64, z = 2 } }
            tick(1)
            eq(withBackground(0xFF565656), 1, "block behind the panel")
            rayResult = nil
            -- looking away
            viewer.dir = { x = 0, y = 0, z = -1 }
            tick(1)
            eq(withBackground(0xFF3A3A3A), 1, "looked away")
            viewer.dir = { x = 0, y = 0, z = 1 }
            tick(1)

            local s = shield()
            near(s.props.hitbox.w, 3); assert(s.props.hitbox.h > 0.5)
            s.click(viewer, "off")
            eq(clicks, 0, "off hand ignored")
            s.click(viewer, "main")
            eq(clicks, 1); eq(last, viewer)
            eq(withBackground(0xFF262626), 1, "pressed: only the press overlay is visible")
            tick(4)
            eq(withBackground(0xFF262626), 0, "press released")
            s.attack(viewer)
            eq(clicks, 2, "attack clicks too")
            -- a click outside every widget does nothing
            s.click(player(1.45, 64, -3, 0, 0, 1), "main")
            eq(clicks, 2)
            s.click(player(0, 70, -3, 0, 0, 1), "main")
            eq(clicks, 2, "missed the panel")
            -- disabled buttons ignore clicks
            score:set(10)
            s.click(viewer, "main")
            eq(clicks, 2, "disabled")
            eq(withBackground(0xFF2A2A2A), 1, "disabled style")
            """.trimIndent()
        )
    }

    @Test
    fun `props bind to refs and functions, remove disposes everything`() {
        run(
            demo + """
            local title = p:get("title")
            eq(title.p.text, "Score: 0")
            local text
            for _, c in ipairs(cores) do if c.kind == "text" and type(c.props.text) == "table" and c.props.text.text == "Score: 0" then text = c end end
            assert(text, "label display")
            score:set(3)
            eq(title.p.text, "Score: 3")
            eq(text.props.text.text, "Score: 3")
            assert(liveCores() >= 3)
            eq(liveTasks(), 1)

            p:remove()
            eq(liveCores(), 0, "every display removed")
            eq(liveTasks(), 0, "hover task cancelled")
            local before = totalSets()
            score:set(5)
            eq(totalSets(), before, "no binding survives remove")
            p:remove() -- idempotent
            """.trimIndent()
        )
    }

    @Test
    fun `show and each rebuild only their subtree`() {
        run(
            """
            local flag, list = ref.new(false), ref.new({ "a" })
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 3, world = world } {
                ui.col {
                    ui.text { id = "static", "hello" },
                    ui.show(flag, ui.button { id = "extra", "X" }),
                    ui.each(list, function(item) return item end, function(item, i) return ui.text { id = "item" .. i, item } end),
                },
            }
            local static = p:get("static")
            local before = liveCores()
            eq(p:get("extra"), nil); assert(p:get("item1")); eq(p:get("item2"), nil)
            local staticSets = (function() for _, c in ipairs(cores) do if c.props.text and c.props.text.text == "hello" then return c.sets end end end)()
            flag:set(true)
            assert(p:get("extra"), "shown")
            assert(liveCores() > before, "button displays added")
            eq(p:get("static"), static, "untouched node survives")
            list:set({ "a", "b", "c" })
            assert(p:get("item3"))
            list:set({})
            eq(p:get("item1"), nil)
            flag:set(false)
            eq(p:get("extra"), nil)
            eq(liveCores(), before - 1, "only the static label and the shield remain next to the removed ones")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `each keeps the node of a key that stays, removes a key that left and follows the list order`() {
        run(
            """
            local list = ref.new({ "a", "b", "c" })
            local built = {}
            local function labelled(s)
                local n = 0
                for _, k in ipairs(cores) do
                    if k.valid and type(k.props.text) == "table" and k.props.text.text == s then n = n + 1 end
                end
                return n
            end
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.col { gap = 0.1,
                    ui.each(list, function(item) return item end, function(item)
                        built[item] = (built[item] or 0) + 1
                        return ui.text { id = "t" .. item, item }
                    end),
                },
            }
            local a, b, c = p:get("ta"), p:get("tb"), p:get("tc")
            eq(labelled("b"), 1)
            list:set({ "c", "a", "d" })
            eq(p:get("ta"), a, "a stays: the same node")
            eq(p:get("tc"), c, "c stays: the same node")
            eq(p:get("tb"), nil, "b left")
            eq(labelled("b"), 0, "the display of b is removed")
            eq(labelled("d"), 1, "d is drawn")
            eq(built.a, 1); eq(built.b, 1); eq(built.d, 1, "fn runs once per key")
            assert(c.rect.y < a.rect.y and a.rect.y < p:get("td").rect.y, "children follow the list order")
            list:set({})
            eq(labelled("a"), 0); eq(labelled("c"), 0)
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `a hovered button keeps its hover look when ui each moves it`() {
        run(
            """
            local list = ref.new({ "a", "b", "c" })
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.col { gap = 0.1,
                    ui.each(list, function(item) return item end, function(item)
                        return ui.button { id = "b" .. item, item }
                    end),
                },
            }
            viewer = player(0, 64, 3, 0, 0, -1)
            mc.players[1] = viewer
            -- look at the middle of a widget's rectangle
            local function aim(node)
                local f, r = p.instances.shared.frame, node.rect
                viewer.eyePos = { x = r.x + r.w / 2 - f.w / 2, y = 64 + f.h / 2 - (r.y + r.h / 2), z = 3 }
            end
            local a = p:get("ba")
            aim(a); tick(1)
            eq(withBackground(0xFF565656), 1, "a is hovered")
            list:set({ "c", "a", "b" })
            eq(p:get("ba"), a, "a stays: the same node")
            eq(p.instances.shared.shown["p0"], a, "the viewer still hovers a")
            eq(withBackground(0xFF565656), 1, "a keeps its hover look at its new place")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `each rejects duplicate keys and the two-argument form`() {
        run(
            """
            local ok, err = pcall(function()
                ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                    ui.each({ "a", "b" }, function() return "k" end, function(item) return ui.text(item) end),
                }
            end)
            assert(not ok and err == "ui3d: duplicate key 'k' in ui.each", tostring(err))
            ok, err = pcall(ui.each, { "a" }, function(item) return ui.text(item) end)
            assert(not ok and err:find("takes a key function and a builder", 1, true), tostring(err))
            """.trimIndent()
        )
    }

    @Test
    fun `a style without fg draws in the text colour instead of failing`() {
        run(
            """
            local th = ui.theme({ gold = { bg = 0xFFCC9900 } })
            eq(ui.resolveStyle(th, "gold", nil).fg, 0xFFFFFFFF, "fg falls back to white")
            eq(ui.resolveStyle(th, "gold", "hover").fg, 0xFFFFFFFF)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 3, world = world, theme = { gold = { bg = 0xFFCC9900 } } } {
                ui.row { gap = 0.1,
                    ui.button { "A", style = "gold" },
                    ui.text { "T", style = "gold" },
                },
            }
            eq(withBackground(0xFFCC9900), 1, "the button draws its background")
            local color
            for _, k in ipairs(cores) do
                if k.valid and type(k.props.text) == "table" and k.props.text.text == "A" then color = k.props.text.color end
            end
            eq(color, "#ffffff", "the label takes the text colour")
            p:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `a panel whose build fails leaves no display behind`() {
        run(
            """
            local before = liveCores()
            local ok, err = pcall(function()
                ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                    ui.button { "x", style = "nope" },
                }
            end)
            assert(not ok and err == "ui3d: unknown style 'nope'", tostring(err))
            eq(liveCores(), before, "a build that binds a bad style removes its shield")

            ok = pcall(function()
                ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                    ui.col { ui.text "a", ui.icon "nope" },
                }
            end)
            assert(not ok)
            eq(liveCores(), before, "a build that fails while rendering removes what it drew")

            mc.players[1] = player(0, 64, 3, 0, 0, -1)
            mc.players[2] = player(5, 64, 5, 0, 0, -1)
            ok = pcall(function()
                ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } (function(pl)
                    if pl.uuid == "p5" then error("no tree", 0) end
                    return ui.text("hi")
                end)
            end)
            assert(not ok)
            eq(liveCores(), before, "the instance of the first player is removed too")
            """.trimIndent()
        )
    }

    @Test
    fun `composition recipes forward props so Refs stay bound and unpack children last`() {
        run(
            """
            -- recipe 1: the wrapper forwards the props table; the panel binds the Refs and functions in it
            local function dangerButton(props)
                local p = {}
                for k, v in pairs(props) do p[k] = v end
                p.style = p.style or "danger"
                return ui.button(p)
            end
            -- recipe 2: numeric entries are the children; table.unpack comes last, so every value expands
            local function card(props)
                return ui.col { pad = 0.1, gap = 0.05, table.unpack(props) }
            end
            -- anywhere else a call keeps only its first value
            eq(#{ table.unpack({ 1, 2, 3 }), 4 }, 2)
            eq(#{ 4, table.unpack({ 1, 2, 3 }) }, 4)

            local locked = ref.new(true)
            local clicks = 0
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 3, world = world } {
                card {
                    ui.text { id = "title", "Shop" },
                    dangerButton { id = "buy", "Buy", disabled = locked, onClick = function() clicks = clicks + 1 end },
                    dangerButton { id = "exit", "Exit", style = "button" },
                    dangerButton { id = "more", "More", disabled = function() return not locked:get() end },
                },
            }
            local buy = p:get("buy")
            eq(buy.p.style, "danger", "the wrapper's default style")
            eq(p:get("exit").p.style, "button", "an explicit style wins")
            eq(buy.p.disabled, true, "a Ref is bound through the wrapper")
            assert(buy.handlers.click, "onClick is forwarded")
            eq(p:get("more").p.disabled, false, "a function is bound through the wrapper")
            locked:set(false)
            eq(buy.p.disabled, false, "the Ref moves the forwarded prop")
            eq(p:get("more").p.disabled, true, "the function follows its Ref")
            eq(#buy.parent.children, 4, "the card holds all four children")
            eq(buy.parent.kind, "col")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `text and button take core format templates`() {
        run(
            """
            local hp, ready = ref.new(5), ref.new(false)
            local theme = { icons = { coin = { glyph = "C", font = "a:b" } } }
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 4, world = world, theme = theme } {
                ui.col {
                    ui.text { id = "a", "HP {hp}/{max}", args = { hp = hp, max = 20 } },
                    ui.text("{{literal}} {n}", { n = 1 }),
                    ui.button { id = "b", "Ready: {ready}", args = { ready = ready }, onClick = function() end },
                    ui.text { id = "c", "Price ", ui.icon "coin", " {n}", args = { n = hp } },
                    ui.text { id = "d", "plain" },
                },
            }
            eq(p:get("a").p.text, "HP 5/20")
            eq(p:get("b").p.text, "Ready: false")
            hp:set(7); ready:set(true)
            eq(p:get("a").p.text, "HP 7/20")
            eq(p:get("b").p.text, "Ready: true")
            eq(p:get("c").p.parts[3], " 7")
            eq(p:get("d").p.text, "plain")
            assert(not pcall(ui.text, "x", 5), "args must be a table")
            local a = p:get("a")
            p:remove()
            hp:set(1)
            eq(a.p.text, "HP 7/20", "removed panels stop following")
            """.trimIndent()
        )
    }

    @Test
    fun `toggle writes its ref and a factory panel builds one tree per player`() {
        run(
            """
            local on = ref.new(false)
            local changes = 0
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 1, world = world } {
                ui.toggle { id = "t", value = on, onChange = function(v) changes = changes + 1 end },
            }
            local viewer = player(0, 64, 3, 0, 0, -1)
            mc.players[1] = viewer
            shield().click(viewer, "main")
            eq(on:get(), true); eq(changes, 1)
            shield().click(viewer, "main")
            eq(on:get(), false)
            p:remove()

            local built = {}
            local q = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } (function(pl)
                built[#built + 1] = pl
                return ui.text("hi " .. pl.uuid)
            end)
            eq(#built, 1)
            local before = liveCores()
            mc.players[2] = player(5, 64, 5, 0, 0, -1)
            tick(1)
            eq(#built, 2, "second player gets a tree")
            assert(q:get("none", viewer) == nil)
            mc.players[2] = nil
            tick(1)
            eq(liveCores(), before, "leaving player's displays removed")
            q:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `a per-player panel with shared refs keeps a constant number of displays across range exits and re-entries`() {
        run(
            """
            local sel, title, rows = ref.new(false), ref.new("a"), ref.new({ { k = "x", n = "X" }, { k = "y", n = "Y" } })
            local scroll = ref.new(0)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world, range = 10 } (function(pl)
                return ui.col {
                    ui.show(function() return sel:get() ~= false end, ui.text(function() return title:get() end)),
                    ui.text(function() return title:get() end),
                    ui.list { rows = 3, items = rows, scroll = scroll, key = function(r) return r.k end,
                        render = function(r) return ui.button { r.n } end },
                }
            end)
            local viewer = player(0, 64, 3, 0, 0, -1)
            mc.players[1] = viewer
            p:update()
            local base = liveCores()
            assert(base > 0)
            for i = 1, 4 do
                sel:set(i % 2 == 0 and "k" or false)
                title:set("t" .. i)
                viewer.pos.x = 30
                tick(1)
                eq(liveCores(), 0, "nothing left after exit " .. i)
                viewer.pos.x = 0
                tick(1)
                sel:set(false)
                eq(liveCores(), base, "same count after re-entry " .. i)
            end
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `toggle click plays its press sound and shows no press look`() {
        run(
            """
            eq(ui.resolveStyle(ui.theme(), "toggle", "press").scale, nil, "toggle has no press state")
            local on = ref.new(false)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 1, world = world } {
                ui.toggle { id = "t", value = on },
            }
            local viewer = player(0, 64, 3, 0, 0, -1)
            mc.players[1] = viewer
            tick(1)
            local track
            for _, k in ipairs(cores) do if k.valid and k.props.background == 0xFF555555 then track = k end end
            assert(track, "track of the off toggle")
            local hovered = track.props.transform.s.x
            shield().click(viewer, "main")
            eq(on:get(), true)
            eq(#sounds, 1, "one press sound")
            eq(sounds[1].id, "minecraft:ui.button.click"); near(sounds[1].pitch, 1.2)
            eq(track.props.transform.s.x, hovered, "the hover size stays, no press size")
            tick(4)
            eq(track.props.transform.s.x, hovered, "still no press size")
            p:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `factory panels follow the player's dimension`() {
        run(
            """
            local built = 0
            local q = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } (function(pl)
                built = built + 1
                return ui.text("hi")
            end)
            local pl = player(1, 64, 1, 0, 0, -1)
            pl.world = { name = "the_nether" }
            mc.players[1] = pl
            tick(1)
            eq(built, 0, "other dimension gets no tree")
            pl.world = world
            tick(1)
            eq(built, 1)
            local live = liveCores()
            pl.world = { name = "the_end" }
            tick(1)
            assert(liveCores() < live, "tree dropped on world change")
            q:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `viewers of a shared panel hover different widgets through their own overlays`() {
        run(
            """
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 3, world = world } {
                ui.col { pad = 0.1,
                    ui.row { gap = 0.1,
                        ui.button { id = "a", "A", grow = true },
                        ui.button { id = "b", "B", grow = true },
                    },
                },
            }
            local v1, v2 = player(-0.8, 64, 3, 0, 0, -1), player(0.8, 64, 3, 0, 0, -1)
            mc.players[1], mc.players[2] = v1, v2
            local function manual(fn)
                local n = 0
                for _, k in ipairs(cores) do
                    if k.valid and k.props.viewers == "manual" and fn(k.shownTo) then n = n + 1 end
                end
                return n
            end
            eq(manual(function() return true end), 0, "overlays are created on demand")
            eq(withBackground(0xFF3A3A3A), 2, "both buttons idle")
            tick(1)
            -- each overlay is a quad plus a label; v1 sees A's, v2 sees B's, nobody sees both
            eq(manual(function(t) return t["p-0.8"] end), 2)
            eq(manual(function(t) return t["p0.8"] end), 2)
            eq(manual(function(t) return t["p-0.8"] and t["p0.8"] end), 0, "different widgets")
            eq(withBackground(0xFF3A3A3A), 2, "base buttons stay idle")
            -- v1 moves to B: both see the same overlay, A's overlay is hidden
            v1.eyePos = { x = 0.8, y = 64, z = 3 }
            tick(1)
            eq(manual(function(t) return t["p-0.8"] and t["p0.8"] end), 2, "both on B")
            eq(manual(function(t) return next(t) end), 2, "A's overlay hidden")
            -- a block in front of v2 hides only v2's hover
            rayResult = { hit = { x = 0.8, y = 64, z = 2 } }
            tick(1)
            eq(manual(function(t) return next(t) end), 0, "all occluded")
            rayResult = nil
            tick(1)
            -- v2 leaves
            mc.players[2] = nil
            tick(1)
            eq(manual(function(t) return t["p-0.8"] end), 2, "v1 still hovers B")
            p:remove()
            eq(liveCores(), 0, "overlays removed with the panel")
            """.trimIndent()
        )
    }

    private val twoButtons = """
        local function build(opts, a, b)
            opts.at, opts.width, opts.world = { x = 0, y = 64, z = 0 }, 3, world
            return ui.panel(opts) {
                ui.col { pad = 0.1,
                    ui.row { gap = 0.1,
                        ui.button(a), ui.button(b),
                    },
                },
            }
        end
        local v1, v2 = player(-0.8, 64, 3, 0, 0, -1), player(0.8, 64, 3, 0, 0, -1)
        mc.players[1], mc.players[2] = v1, v2
        -- manual-viewer displays shown to `uuid` (an overlay is a quad plus a label)
        local function overlaysOf(uuid)
            local n = 0
            for _, k in ipairs(cores) do
                if k.valid and k.props.viewers == "manual" and k.shownTo[uuid] then n = n + 1 end
            end
            return n
        end
        local function overlays()
            local n = 0
            for _, k in ipairs(cores) do if k.props.viewers == "manual" then n = n + 1 end end
            return n
        end
    """.trimIndent() + "\n"

    @Test
    fun `hover is per viewer on a shared panel, widgets stay idle and each player sees their own overlay`() {
        run(
            twoButtons + """
            local p = build({}, { "A", grow = true }, { "B", grow = true })
            tick(1)
            eq(withBackground(0xFF3A3A3A), 2, "widgets idle")
            eq(overlaysOf("p-0.8"), 2); eq(overlaysOf("p0.8"), 2)
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `press look shows only to the clicker, the widget itself stays idle`() {
        run(
            twoButtons + """
            local clicks = 0
            local function count() clicks = clicks + 1 end
            -- v1 presses A, v2 does not see it
            local p = build({}, { "A", grow = true, onClick = count }, { "B", grow = true, onClick = count })
            tick(1)
            shield().click(v1, "main")
            eq(clicks, 1)
            eq(withBackground(0xFF262626), 1, "one press overlay")
            eq(withBackground(0xFF3A3A3A), 2, "both widgets stay idle")
            local pressOverlayShown = 0
            for _, k in ipairs(cores) do
                if k.valid and k.props.background == 0xFF262626 and k.shownTo["p-0.8"] and not k.shownTo["p0.8"] then
                    pressOverlayShown = pressOverlayShown + 1
                end
            end
            eq(pressOverlayShown, 1, "only the clicker sees it")
            tick(4)
            eq(withBackground(0xFF262626), 0, "released")
            p:remove()
            eq(liveCores(), 0, "everything removed")
            """.trimIndent()
        )
    }

    // The rectangle a quad display draws, in panel layout coordinates (south-facing panel at x = 0): the background
    // spans -0.4 .. 0.6 of its width around the origin horizontally and 0 .. 1 of its height upwards.
    private val visual = """
        function visual(core, W, H)
            local t, s = core.props.transform.t, core.props.transform.s
            local w, h = s.x / 8, s.y / 4
            return { x0 = t.x - 0.4 * w + W / 2, x1 = t.x + 0.6 * w + W / 2, y0 = H / 2 - (t.y + h), y1 = H / 2 - t.y }
        end
        function quadsWith(argb)
            local out = {}
            for _, k in ipairs(cores) do if k.valid and k.props.background == argb then out[#out + 1] = k end end
            return out
        end
    """.trimIndent() + "\n"

    @Test
    fun `bar fill keeps its left edge for every value`() {
        run(
            visual + """
            local v = ref.new(1)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } { ui.bar { value = v } }
            local W, H = 2, 0.12
            for _, value in ipairs { 1, 0.75, 0.5, 0.25, 0.1 } do
                v:set(value)
                local fill = visual(quadsWith(0xFF33CC33)[1], W, H)
                near(fill.x0, 0, "left edge at value " .. value)
                near(fill.x1, 2 * value, "right edge at value " .. value)
                near(fill.y0, 0); near(fill.y1, H)
            end
            local track = visual(quadsWith(0x80000000)[1], W, H)
            near(track.x0, 0); near(track.x1, 2, "track spans the panel")
            """.trimIndent()
        )
    }

    @Test
    fun `visual rectangle and hit rectangle are the same numbers`() {
        run(
            twoButtons + visual + """
            local p = build({}, { "A", id = "a", grow = true }, { "Longer", id = "b", grow = true })
            local inst = p.instances.shared
            local f = inst.frame
            for _, id in ipairs { "a", "b" } do
                local node = p:get(id)
                local r = node.rect
                -- the background quad of this widget: same size as its layout rectangle
                local best
                for _, k in ipairs(cores) do
                    if k.valid and k.props.background == 0xFF3A3A3A then
                        local q = visual(k, f.w, f.h)
                        if math.abs(q.x0 - r.x) < 1e-6 then best = q end
                    end
                end
                assert(best, "quad for " .. id)
                near(best.x1, r.x + r.w, id .. " right"); near(best.y0, r.y, id .. " top"); near(best.y1, r.y + r.h, id .. " bottom")
                -- just inside every visual edge, the ray picks the widget
                local e = 0.005
                for _, pt in ipairs { { best.x0 + e, best.y0 + e }, { best.x1 - e, best.y0 + e }, { best.x0 + e, best.y1 - e }, { best.x1 - e, best.y1 - e } } do
                    local eye = { x = pt[1] - f.w / 2, y = 64 + f.h / 2 - pt[2], z = 3 }
                    local x, y = ui.project(f, eye, { x = 0, y = 0, z = -1 })
                    eq(ui.hit(inst.root, x, y), node, id .. " edge " .. pt[1] .. "," .. pt[2])
                end
                -- and just outside a visual edge it does not
                local x, y = ui.project(f, { x = best.x0 - e - f.w / 2, y = 64, z = 3 }, { x = 0, y = 0, z = -1 })
                assert(ui.hit(inst.root, x, y) ~= node, id .. " outside")
            end
            """.trimIndent()
        )
    }

    @Test
    fun `button sounds play to the player, disabled widgets stay silent unless configured`() {
        run(
            twoButtons + """
            local th = ui.theme({ button = { sound = { hover = "test:tick", disabled = "test:deny" } } })
            eq(th.button.sound.press, "minecraft:ui.button.click", "theme merges sound fields")
            eq(th.button.sound.volume, 0.6)

            -- default theme: press clicks, hover is silent; the sound goes to the clicker only
            local p = build({}, { "A", grow = true }, { "B", grow = true })
            tick(1)
            eq(#sounds, 0, "hover is silent by default")
            shield().click(v1, "main")
            eq(#sounds, 1); eq(sounds[1].who, "p-0.8"); eq(sounds[1].id, "minecraft:ui.button.click")
            near(sounds[1].volume, 0.6)
            p:remove()

            -- hover sound (theme): each player hears their own hover once
            sounds = {}
            p = build({ theme = { button = { sound = { hover = "test:tick" } } } }, { "A", grow = true }, { "B", grow = true })
            tick(3)
            eq(#sounds, 2, "each viewer hears their own hover once")
            local who = { sounds[1].who, sounds[2].who }; table.sort(who)
            eq(who[1], "p-0.8"); eq(who[2], "p0.8"); eq(sounds[1].id, "test:tick")
            p:remove()

            -- disabled: silent by default, `sound.disabled` plays a deny sound; no hover sound either
            sounds = {}
            mc.players[2] = nil
            p = build({}, { "A", grow = true, disabled = true }, { "B", grow = true })
            tick(2)
            shield().click(v1, "main")
            eq(#sounds, 0, "disabled button is silent")
            p:remove()
            p = build({ theme = { button = { sound = { hover = "test:tick", disabled = "test:deny" } } } }, { "A", grow = true, disabled = true }, { "B", grow = true })
            tick(2)
            eq(#sounds, 0, "no hover sound on a disabled widget")
            shield().click(v1, "main")
            eq(#sounds, 1); eq(sounds[1].id, "test:deny"); eq(sounds[1].who, "p-0.8")
            p:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `icon components, item sprites and theme icons`() {
        run(
            """
            eq(ui.itemSprite("minecraft:diamond"), "minecraft:item/diamond")
            eq(ui.itemSprite("mymod:gem/ruby"), "mymod:item/gem/ruby")
            eq(ui.itemSprite("diamond"), "minecraft:item/diamond")

            local c = ui.iconComponent({ item = "minecraft:diamond" })
            eq(c.type, "object"); eq(c.atlas, "minecraft:items"); eq(c.sprite, "minecraft:item/diamond")
            c = ui.iconComponent({ sprite = "minecraft:block/stone", atlas = "minecraft:blocks" })
            eq(c.atlas, "minecraft:blocks"); eq(c.sprite, "minecraft:block/stone")
            c = ui.iconComponent({ glyph = "\u{E001}", font = "ns:id" })
            eq(c.text, "\u{E001}"); eq(c.font, "ns:id"); eq(c.type, nil)
            c = ui.iconComponent({ head = "Steve" })
            eq(c.type, "object"); eq(c.player, "Steve"); eq(c.hat, true)
            c = ui.iconComponent({ head = setmetatable({ name = "Alex" }, {}), hat = false })
            eq(c.player, "Alex"); eq(c.hat, false)
            local profile = { name = "N", id = { 1, 2, 3, 4 } }
            eq(ui.iconComponent({ head = profile }).player, profile, "a plain table is a profile")
            assert(not pcall(ui.iconComponent, {}), "an empty icon is rejected")

            local th = ui.theme({ icons = { coin = { glyph = "C", font = "a:b" }, gem = { item = "a:gem" } } })
            local r = ui.resolveIcon({ name = "coin" }, th)
            eq(r.glyph, "C"); eq(r.font, "a:b")
            r = ui.resolveIcon({ name = "coin", font = "c:d" }, th)
            eq(r.font, "c:d", "widget fields override the theme icon"); eq(r.glyph, "C")
            eq(ui.resolveIcon({ name = "gem" }, th).item, "a:gem")
            eq(ui.resolveIcon({ item = "x:y" }, th).item, "x:y", "no name: unchanged")
            assert(not pcall(ui.resolveIcon, { name = "nope" }, th), "unknown icon")

            local d = ui.icon "coin"; eq(d.name, "coin"); eq(d.item, nil)
            d = ui.icon { "coin", size = 0.3 }; eq(d.name, "coin"); eq(d.size, 0.3)
            d = ui.icon { glyph = "G", size = 0.3 }; eq(d.kind, "icon"); eq(d.size, 0.3)
            -- a positional string is a theme name, never an item id
            assert(not pcall(ui.resolveIcon, ui.icon "minecraft:diamond", th), "an item id is not a theme icon")
            d = ui.item "minecraft:diamond"; eq(d.kind, "icon"); eq(d.item, "minecraft:diamond"); eq(d.name, nil)
            d = ui.item { "minecraft:diamond", model = true, size = 0.3 }
            eq(d.item, "minecraft:diamond"); eq(d.model, true); eq(d.size, 0.3)
            d = ui.head "Steve"; eq(d.kind, "icon"); eq(d.head, "Steve")
            d = ui.head { "Steve", hat = false }; eq(d.head, "Steve"); eq(d.hat, false)
            local who = { name = "N", id = { 1, 2, 3, 4 } }
            eq(ui.head(who).head, who, "a profile table is the head itself")
            """.trimIndent()
        )
    }

    @Test
    fun `icon width is one constant for layout, render and hit rectangle`() {
        run(
            """
            local display = package_loaded["core:display"]
            local ICON = display.ICON
            near(ICON.w, 0.2); near(ICON.h, 0.2)
            -- an icon counts as ICON.w, a character as 0.15, scaled by size / 0.225
            local parts = { "ab", { kind = "icon" }, "c" }
            near(ui.partsWidth(parts, 0.225), 3 * 0.15 + ICON.w)
            near(ui.partsWidth(parts, 0.45), 2 * (3 * 0.15 + ICON.w), "scales with the size")

            local theme = { icons = { coin = { glyph = "C", font = "a:b" } } }
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 4, world = world, theme = theme } {
                ui.row { align = "start",
                    ui.text { id = "line", "Price: ", ui.icon "coin", " 10", align = "left" },
                    ui.icon { id = "dia", item = "minecraft:diamond" },
                    ui.icon { id = "mdl", item = "minecraft:diamond", model = true },
                },
            }
            local f = p.instances.shared.frame

            -- the text line: the layout width is the inline width, and the label is centred in that rectangle
            local line = p:get("line")
            near(line.rect.w, ui.partsWidth({ "Price: ", { kind = "icon" }, " 10" }, 0.2), "layout width")
            local label
            for _, k in ipairs(cores) do if k.props.text and type(k.props.text) == "table" and k.props.text.extra then label = k end end
            assert(label, "inline text component")
            eq(label.props.text.extra[1].text, "Price: ")
            eq(label.props.text.extra[2].text, "C"); eq(label.props.text.extra[2].font, "a:b")
            eq(label.props.text.extra[3].text, " 10")
            local centre = label.props.transform.t.x + f.w / 2
            near(centre, line.rect.x + line.rect.w / 2, "label centred on the layout rectangle")

            -- a standalone icon: scale * glyph width == the layout rectangle
            local dia = p:get("dia")
            near(dia.rect.w, ICON.w * 0.2 / 0.225, "icon layout width"); near(dia.rect.h, ICON.h * 0.2 / 0.225)
            local sprite
            for _, k in ipairs(cores) do
                if k.props.text and type(k.props.text) == "table" and k.props.text.sprite then sprite = k end
            end
            assert(sprite, "sprite display")
            eq(sprite.props.text.sprite, "minecraft:item/diamond"); eq(sprite.props.text.atlas, "minecraft:items")
            near(sprite.props.transform.s.x * ICON.w, dia.rect.w, "render width")
            near(sprite.props.transform.s.y * ICON.h, dia.rect.h, "render height")

            -- hit: just inside the rectangle's edges the ray picks the icon's widget, via the same rectangle
            local mdl = p:get("mdl")
            eq(mdl.kind, "icon"); near(mdl.rect.w, 0.2)
            local item
            for _, k in ipairs(cores) do if k.kind == "item" then item = k end end
            assert(item and item.props.mode == "gui", "model icon is an item display")
            """.trimIndent()
        )
    }

    @Test
    fun `scroll helpers - wheel steps wrap at 0 and 8, jumps are not steps, clamp, window and scrollbar parts`() {
        run(
            """
            local s = package_loaded['core:ui3d.scroll']
            eq(s.slotDelta(0, 1), 1); eq(s.slotDelta(1, 0), -1)
            eq(s.slotDelta(8, 0), 1, "8 to 0 is one step on"); eq(s.slotDelta(0, 8), -1, "0 to 8 is one step back")
            eq(s.slotDelta(3, 5), 2); eq(s.slotDelta(5, 3), -2); eq(s.slotDelta(0, 3), 3); eq(s.slotDelta(3, 0), -3)
            eq(s.slotDelta(4, 4), 0)
            eq(s.clamp(10, 5, 2), 3); eq(s.clamp(-1, 5, 2), 0); eq(s.clamp(1.7, 5, 2), 1); eq(s.clamp(4, 1, 3), 0)
            local w = s.window({ "a", "b", "c", "d", "e" }, 3, 2)
            eq(#w, 2); eq(w[1].index, 4); eq(w[2].item, "e")
            eq(#s.window({ "a" }, 0, 3), 1, "fewer items than rows")
            local above, below = s.bar(10, 3, 4); eq(above, 4); eq(below, 3)
            above, below = s.bar(10, 3, 20); eq(above, 7); eq(below, 0)
            above, below = s.bar(2, 3, 0); eq(above, 0); eq(below, 0, "no more items than rows: the thumb fills the track")
            """.trimIndent()
        )
    }

    @Test
    fun `a list shows the window of its scroll Ref, clamps the Ref, and shows fewer rows for fewer items`() {
        run(
            """
            local items, offset = ref.new({ "a", "b", "c", "d", "e" }), ref.new(0)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { id = "l", rows = 2, items = items, scroll = offset,
                    render = function(item) return ui.text { id = "r" .. item, item } end },
            }
            assert(p:get("ra") and p:get("rb") and not p:get("rc"), "the first window")
            offset:set(2)
            assert(p:get("rc") and p:get("rd") and not p:get("rb"), "the window moved")
            offset:set(10)
            eq(offset:get(), 3, "an offset past the end is clamped to the last window")
            assert(p:get("rd") and p:get("re") and not p:get("rc"), "the last window")
            offset:set(-4)
            eq(offset:get(), 0, "a negative offset is clamped too")
            offset:set(2)
            items:set({ "a", "b", "c", "d", "e", "f", "g" })
            eq(offset:get(), 2, "growing the items keeps the offset")
            items:set({ "a" })
            eq(offset:get(), 0, "shrinking the items clamps the Ref")
            eq(#ui.flat(p:get("l")), 1, "one row for one item, no placeholders")
            near(p:get("l").rect.h, p:get("ra").rect.h, "the list keeps the height of the rows it shows")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `scrolling by one keeps the nodes of the rows still shown, the default key is the absolute index`() {
        run(
            """
            local offset = ref.new(0)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { id = "l", rows = 2, items = { "a", "b", "c", "d" }, scroll = offset,
                    render = function(item, i) return ui.text { id = "r" .. i, item } end },
            }
            local r1, r2 = p:get("r1"), p:get("r2")
            offset:set(1)
            eq(p:get("r2"), r2, "absolute index 2 is still shown: the same node")
            assert(r1.removed and p:get("r1") == nil, "index 1 left")
            local r3 = p:get("r3")
            eq(r3.p.text, "c", "index 3 is built")
            offset:set(2)
            eq(p:get("r3"), r3, "index 3 is still shown: the same node")
            eq(p:get("r4").p.text, "d")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `with the default key a replaced item rebuilds its row, an equal item keeps it, a script key keeps it as given`() {
        run(
            """
            local items = ref.new({ "a", "b", "c", "d" })
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { id = "l", rows = 3, items = items,
                    render = function(item, i) return ui.text { id = "r" .. i, item } end },
            }
            local r1, r2, r3 = p:get("r1"), p:get("r2"), p:get("r3")
            items:set({ "a", "X", "c", "d" })
            eq(p:get("r2").p.text, "X", "index 2 shows the replaced item")
            assert(p:get("r2") ~= r2 and r2.removed, "the row at index 2 is built again")
            assert(p:get("r1") == r1 and p:get("r3") == r3, "rows whose item is unchanged are kept")
            local r2x = p:get("r2")
            items:set({ "a", "X", "c", "d" })
            eq(p:get("r2"), r2x, "an equal item at the same index keeps its row")

            local keyed = ref.new({ "a", "b" })
            local q = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { id = "k", rows = 2, items = keyed, key = function(item, i) return i end,
                    render = function(item, i) return ui.text { id = "s" .. i, item } end },
            }
            local s2 = q:get("s2")
            keyed:set({ "a", "X" })
            eq(q:get("s2"), s2, "a script key keeps the node as the key says")
            eq(q:get("s2").p.text, "b", "and the row keeps the item it was built with")
            p:remove(); q:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `a custom key follows its item across a reorder`() {
        run(
            """
            local items = ref.new({ "x", "y", "z" })
            local q = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { id = "k", rows = 2, items = items, key = function(item) return item end,
                    render = function(item) return ui.text { id = "k" .. item, item } end },
            }
            local y = q:get("ky")
            items:set({ "z", "y", "x" })
            eq(q:get("ky"), y, "y keeps its node after the reorder")
            eq(q:get("kx"), nil, "x is out of the window")
            assert(q:get("kz"), "z is built")
            q:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `a list with a repeated key fails the build like ui each, and bad arguments are errors`() {
        run(
            """
            local ok, err = pcall(function()
                ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                    ui.list { rows = 1, items = { "a", "b", "c" }, key = function() return "k" end,
                        render = function(item) return ui.text(item) end },
                }
            end)
            assert(not ok and err == "ui3d: duplicate key 'k' in ui.each", tostring(err))
            local function fails(f) return not pcall(f) end
            local function render() end
            assert(fails(function() ui.list { rows = 0, items = {}, render = render } end), "rows below 1")
            assert(fails(function() ui.list { rows = 1.5, items = {}, render = render } end), "rows must be whole")
            assert(fails(function() ui.list { rows = 2, render = render } end), "items are required")
            assert(fails(function() ui.list { rows = 2, items = {} } end), "render is required")
            assert(fails(function() ui.list { rows = 2, items = {}, render = render, scroll = 3 } end), "scroll is a Ref")
            assert(fails(function() ui.scrollbar { rows = 2, total = 4 } end), "scroll is required")
            assert(fails(function() ui.scrollbar { rows = 2, scroll = ref.new(0) } end), "total is required")
            """.trimIndent()
        )
    }

    @Test
    fun `items may be a table, a Ref or a function, and a Ref swapped for a shorter list is followed`() {
        run(
            """
            local base = ref.new({ "a", "b", "c" })
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { id = "l", rows = 2, items = function() return base:get() end, key = function(item) return item end,
                    render = function(item) return ui.text { id = "t" .. item, item } end },
            }
            assert(p:get("tb"), "a function gives the items")
            base:set({ "x" })
            assert(p:get("tx") and not p:get("tb"), "the shorter list shows")
            eq(p:get("l").list.count(), 1)
            local list, scroll = ref.new({ "p", "q", "r", "s" }), ref.new(2)
            local r = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { id = "m", rows = 2, items = list, scroll = scroll,
                    render = function(item) return ui.text { id = "m" .. item, item } end },
            }
            eq(scroll:get(), 2)
            list:set({ "p" })
            eq(scroll:get(), 0, "the Ref follows the shorter list")
            r:remove(); p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `scrollbar spacers and thumb follow the scroll and the total, its track and thumb are drawn`() {
        run(
            """
            local scroll, total = ref.new(4), ref.new(10)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 1, world = world } {
                ui.scrollbar { id = "sb", scroll = scroll, total = total, rows = 3 },
            }
            local function grows()
                local bar = p:get("sb").children[2].children
                return bar[1].p.grow, bar[2].p.grow, bar[3].p.grow
            end
            local a, t, b = grows()
            eq(a, 4, "items above the thumb"); eq(t, 3, "thumb of rows"); eq(b, 3, "items below")
            eq(withBackground(0x80000000), 1, "track"); eq(withBackground(0xFFAAAAAA), 1, "thumb")
            scroll:set(20)
            a, t, b = grows()
            eq(a, 7, "clamped to the last window"); eq(b, 0)
            total:set(2)
            a, t, b = grows()
            eq(a, 0); eq(t, 3, "no more items than rows: full thumb"); eq(b, 0)
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `the wheel scrolls the list under the crosshair, the other list stays, and a step at the end is still cancelled`() {
        run(
            """
            local function threeItems(id)
                return ui.list { id = id, rows = 2, items = { "a", "b", "c" },
                    render = function(item) return ui.button { id = id .. item, item } end }
            end
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 3, world = world } {
                ui.row { gap = 0.1, threeItems("left"), threeItems("right") },
            }
            local v = player(0, 64, 3, 0, 0, -1)
            mc.players[1] = v
            aimAt(p, "right", v)
            eq(wheel(3, 4, v), true, "a step down over a list is cancelled")
            eq(p:get("right").list.scroll:get(), 1, "the list under the crosshair scrolls")
            eq(p:get("left").list.scroll:get(), 0, "the other list stays")
            eq(wheel(4, 3, v), true, "a step up")
            eq(p:get("right").list.scroll:get(), 0)
            eq(wheel(0, 8, v), true, "a step up past the top is still cancelled")
            eq(p:get("right").list.scroll:get(), 0, "and does not move the list")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `off the list, a number-key jump, a block in between, another world or a removed panel leave the slot alone`() {
        run(
            """
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 3, height = 2, world = world } {
                ui.col {
                    ui.list { id = "l", rows = 1, items = { "a", "b" }, render = function(item) return ui.text(item) end },
                    ui.text { id = "t", "under the list" },
                },
            }
            local v = player(0, 64, 3, 0, 0, -1)
            mc.players[1] = v
            aimAt(p, "t", v)
            eq(wheel(3, 4, v), false, "a text is not a list")
            v.eyePos = { x = 0, y = 63.5, z = 3 } -- the panel's lower right corner, below the list
            eq(wheel(3, 4, v), false, "the panel, off the list")
            aimAt(p, "l", v)
            eq(wheel(3, 5, v), false, "a jump of two slots is vanilla")
            eq(wheel(5, 3, v), false, "a jump back of two slots is vanilla")
            eq(wheel(2, 2, v), false, "no change")
            eq(p:get("l").list.scroll:get(), 0)
            rayResult = { hit = { x = 0, y = 64, z = 2 } }
            eq(wheel(3, 4, v), false, "a block between the eye and the panel")
            rayResult = nil
            local away = player(0, 64, 3, 0, 0, -1)
            away.world = { name = "the_nether" }
            aimAt(p, "l", away)
            eq(wheel(3, 4, away), false, "a player in another world")
            p:remove()
            -- the view ray still points at the list's old place; nothing is there now
            eq(wheel(3, 4, v), false, "a removed panel")
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `the wheel handler is registered once, by the first list built in the state`() {
        run(
            """
            eq(mc.handlers["player.held_slot"], nil, "no list yet")
            local a = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { rows = 1, items = { "a" }, render = function(item) return ui.text(item) end },
            }
            assert(mc.handlers["player.held_slot"], "registered by the first list")
            eq(mc.ons, 1)
            local b = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.list { rows = 1, items = { "a" }, render = function(item) return ui.text(item) end },
            }
            eq(mc.ons, 1, "a second list registers nothing")
            a:remove(); b:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `a per-player list scrolls for the player who points at it, and a list inside ui show captures only while shown`() {
        run(
            """
            local v1, v2 = player(-0.8, 64, 3, 0, 0, -1), player(0.8, 64, 3, 0, 0, -1)
            mc.players[1], mc.players[2] = v1, v2
            local q = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } (function()
                return ui.list { id = "l", rows = 1, items = { "a", "b" }, render = function(item) return ui.text(item) end }
            end)
            aimAt(q, "l", v1)
            eq(wheel(3, 4, v1), true)
            eq(q:get("l", v1).list.scroll:get(), 1, "v1's own list")
            eq(q:get("l", v2).list.scroll:get(), 0, "v2's list is untouched")
            q:remove()
            eq(liveCores(), 0)

            local flag = ref.new(true)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.col { ui.show(flag, ui.list { id = "s", rows = 1, items = { "a", "b" },
                    render = function(item) return ui.text(item) end }) },
            }
            aimAt(p, "s", v1)
            eq(wheel(3, 4, v1), true, "shown")
            flag:set(false)
            eq(wheel(4, 5, v1), false, "hidden: nothing is under the ray")
            flag:set(true)
            aimAt(p, "s", v1)
            eq(wheel(5, 6, v1), true, "shown again")
            eq(p:get("s").list.scroll:get(), 1, "the list keeps its scroll Ref")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `a scroll Ref shared by a list and a scrollbar moves both`() {
        run(
            """
            local items, offset = ref.new({ "a", "b", "c", "d" }), ref.new(0)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.row { gap = 0.05,
                    ui.list { id = "l", rows = 2, items = items, scroll = offset,
                        render = function(item) return ui.text(item) end },
                    ui.scrollbar { id = "sb", scroll = offset, total = function() return #items:get() end, rows = 2 },
                },
            }
            local v = player(0, 64, 3, 0, 0, -1)
            mc.players[1] = v
            aimAt(p, "l", v)
            eq(wheel(3, 4, v), true)
            eq(offset:get(), 1, "the list scrolled")
            local bar = p:get("sb").children[2].children
            eq(bar[1].p.grow, 1, "the scrollbar's top moved"); eq(bar[3].p.grow, 1, "and its bottom")
            p:remove()
            eq(liveCores(), 0)
            """.trimIndent()
        )
    }

    @Test
    fun `wrapText breaks words, long words, newlines and cuts with an ellipsis`() {
        run(
            """
            local px = 0.2 / 9 -- one pixel of advance at size 0.2
            local function wrap(s, w, o) return ui.wrapText(s, w and w * px, o) end
            local function same(lines, want, what)
                eq(#lines, #want, (what or "") .. " line count")
                for i, l in ipairs(want) do eq(lines[i], l, (what or "") .. " line " .. i) end
            end
            -- advances (px): letters and digits 6, except f k 5, i 2, l 3, t 4; space 4; "…" 8

            same(wrap("one two three four", 40), { "one two", "three", "four" })
            same(wrap("one two", 38), { "one two" }, "exact fit")
            same(wrap("one two", 37), { "one", "two" }, "one px short")
            same(wrap("short", nil), { "short" })
            same(wrap("a  b", 100), { "a b" }, "runs of spaces collapse")
            -- a word longer than the line is broken, and the next word follows on the last piece
            same(wrap("abcdefghij kl", 24), { "abcd", "efgh", "ij kl" })
            same(wrap("abcdefghij kl", 36), { "abcdef", "ghij kl" })
            -- newline forces a break; empty paragraphs are empty lines
            same(wrap("ab\ncd ef\n\ngh", 200), { "ab", "cd ef", "", "gh" })
            same(wrap("ab\ncd", nil), { "ab", "cd" })
            same(wrap("ab", 0), { "a", "b" }, "never narrower than one character")
            local _, w = wrap("one two three four", 40)
            near(w, 38 * px, "width of the widest line")

            -- narrow glyphs fit more per line than wide ones
            same(wrap("iiiiiiiiii", 20), { "iiiiiiiiii" }, "10 x 2 px")
            same(wrap("WWWWWWWWWW", 20), { "WWW", "WWW", "WWW", "W" }, "wide letters")

            -- maxLines: the last line ends with an ellipsis and still fits
            same(wrap("one two three four", 40, { maxLines = 2 }), { "one two", "three\226\128\166" })
            same(wrap("one two three four", 40, { maxLines = 1 }), { "one tw\226\128\166" })
            same(wrap("abcdefghij", 30, { maxLines = 1 }), { "abc\226\128\166" })
            same(wrap("1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6", 40, { maxLines = 2 }), { "1 2 3 4", "5 6 7\226\128\166" }, "no space before the ellipsis")
            same(wrap("one two", 40, { maxLines = 2 }), { "one two" }, "no ellipsis when nothing is cut")

            -- Cyrillic uses the vanilla bitmap advances (к 5, д 7, ы 7, others 6), not the byte count
            local lines, cw = wrap("Привет мир как дела", 70)
            same(lines, { "Привет мир", "как дела" })
            near(cw, 58 * px); near(cw, ui.partsWidth({ "Привет мир" }, 0.2))
            same(wrap("Алмазный меч", 50, { maxLines = 1 }), { "Алмазн\226\128\166" }, "cut Cyrillic on character bounds")
            -- format codes have no width
            same(wrap("\194\167cabc \194\167ldef", 100), { "\194\167cabc \194\167ldef" })
            near(ui.partsWidth({ "\194\167cabc" }, 0.2), 18 * px)
            -- a sentence from Planefall: the old 6-px-per-character estimate said 330 px, the font says 289
            near(ui.partsWidth({ "Вампирический II: 3% вампиризма. На III: 5% вампиризма." }, 0.2), 289 * px)
            """.trimIndent()
        )
    }

    @Test
    fun `wrapped text sizes col and row layouts and follows its ref`() {
        run(
            """
            local px = 0.2 / 9
            local text = ref.new("one two three four")
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 40 * px + 0.2, world = world } {
                ui.col { pad = 0.1, gap = 0.1,
                    ui.text { text, wrap = true, id = "t" },
                    ui.text { "tail", id = "tail" },
                },
            }
            local t, tail = p:get("t"), p:get("tail")
            eq(#t.lines, 3); near(t.rect.h, 3 * 0.2); near(t.rect.w, 40 * px)
            near(tail.rect.y, 0.1 + 3 * 0.2 + 0.1, "the next widget sits below the wrapped lines")
            local label
            for _, k in ipairs(cores) do if k.kind == "text" and k.props.text and k.props.text.text == "one two\nthree\nfour" then label = k end end
            assert(label, "one display holds the lines joined by newlines")
            eq(label.props.align, "left", "wrapped text is left aligned by default")

            text:set("1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6")
            eq(#t.lines, 4); near(t.rect.h, 4 * 0.2)
            near(tail.rect.y, 0.1 + 4 * 0.2 + 0.1, "relayout after the ref changed")
            eq(label.props.text.text, "1 2 3 4\n5 6 7 8\n9 0 1 2\n3 4 5 6")

            t:set { maxLines = 2 }
            eq(#t.lines, 2); eq(label.props.text.text, "1 2 3 4\n5 6 7\226\128\166")
            near(tail.rect.y, 0.1 + 2 * 0.2 + 0.1)
            p:remove()

            -- in a row the wrapped text takes the width the siblings leave and reports its widest line
            local q = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 2, world = world } {
                ui.row { gap = 0.1,
                    ui.box { w = 1, h = 0.2 },
                    ui.text { "aa bb cc dd ee ff gg hh", wrap = true, id = "r" },
                },
            }
            local r = q:get("r")
            local avail = 2 - 1 - 0.1
            assert(r.rect.w <= avail + 1e-9, "fits the room left")
            eq(#r.lines, 4); near(r.rect.h, 4 * 0.2)
            q:remove()

            -- without `wrap` nothing changes: one line, width from the glyph advances
            local s = ui.panel { at = { x = 0, y = 64, z = 0 }, world = world } { ui.text { "one two three", id = "s" } }
            local n = s:get("s")
            eq(n.lines, nil); near(n.rect.h, 0.2); near(n.rect.w, 70 * px)
            s:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `list rows with wrapped text size the list by their lines and re-wrap with the items`() {
        run(
            """
            local px = 0.2 / 9
            local items, offset = ref.new({ "one two three four", "ab" }), ref.new(0)
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 50 * px, world = world } {
                ui.row {
                    ui.list { id = "l", rows = 2, items = items, scroll = offset, grow = true,
                        render = function(item, i) return ui.text { id = "r" .. i, item, wrap = true } end },
                    ui.scrollbar { id = "sb", w = 0.1, rows = 2, total = 2, scroll = offset },
                },
            }
            local l = p:get("l")
            eq(#p:get("r1").lines, 3); eq(#p:get("r2").lines, 1)
            near(l.rect.h, 4 * 0.2, "the list is as tall as the lines of its rows")
            near(p:get("r2").rect.y, p:get("r1").rect.y + 3 * 0.2, "the second row sits below the wrapped one")
            items:set({ "ab", "ab" })
            eq(#p:get("r1").lines, 1)
            near(l.rect.h, 2 * 0.2, "a changed item re-wraps and the list shrinks")
            p:remove()
            """.trimIndent()
        )
    }

    @Test
    fun `a grow spacer next to a wrapped text takes no share of the row width`() {
        run(
            """
            local px = 0.2 / 9
            -- icon 20 px, text, spacer, fixed price 30 px in a 200 px row: the text gets everything but the fixed parts
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, width = 200 * px, world = world } {
                ui.row { w = 200 * px, align = "center",
                    ui.box { w = 20 * px },
                    ui.text { "Alpha beta gamma", wrap = true, maxLines = 1, id = "name" },
                    ui.box { grow = true, id = "gap" },
                    ui.box { w = 30 * px },
                },
            }
            eq(p:get("name").lines[1], "Alpha beta gamma", "the name is not cut to half of the free width")
            near(p:get("name").rect.x, 20 * px)
            near(p:get("gap").rect.w, 200 * px - 20 * px - p:get("name").rect.w - 30 * px, "the spacer takes what is left")
            p:remove()
            """.trimIndent()
        )
    }
    @Test
    fun `private panels read the authoritative roster once per tick`() {
        run(
            """
            local reads, wrapped = 0, 0
            setmetatable(world, { __index = function(_, key)
                if key == "players" then
                    reads = reads + 1
                    local roster = {}
                    for _, p in ipairs(mc.players) do
                        if p.uuid ~= "other-world" then
                            wrapped = wrapped + 1
                            roster[#roster + 1] = p
                        end
                    end
                    return roster
                end
            end })
            for i = 1, 100 do
                local p = player(i + 100, 64, 3, 0, 0, -1)
                p.world = { name = world.name } -- live wrappers are fresh tables
                mc.players[#mc.players + 1] = p
            end
            local visitor = player(0, 64, 3, 0, 0, -1)
            visitor.uuid = "other-world"
            visitor.world = { name = world.name } -- same path, a different namespace
            mc.players[#mc.players + 1] = visitor
            local p = ui.panel { at = { x = 0, y = 64, z = 0 }, world = world, range = 10 } (function()
                error("no players from this world are within range")
            end)
            eq(next(p.instances), nil)
            reads, wrapped = 0, 0
            tick(1)
            eq(reads, 1); eq(wrapped, 100); eq(next(p.instances), nil)
            p:remove()
            """.trimIndent()
        )
    }

}
