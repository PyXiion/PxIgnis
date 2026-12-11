-- Smoke-скрипт: положить в config/ignis/ пустого сервера, дождаться "[SMOKE] all done" в логе
-- ("[SMOKE] done" — конец первой фазы, дальше проверки с сущностями и перезагрузкой идут по таймерам).
-- Каждая строка — OK или FAIL <причина>. Дополняется по мере выполнения пакетов FIX-SPEC.
-- run(fn) replaces pcall, e.g. with async.task(fn):wait(true); returns ok, err.
local function step(name, fn, run)
    local ok, err = (run or pcall)(fn)
    print("[SMOKE] " .. name .. ": " .. (ok and "OK" or ("FAIL " .. tostring(err))))
end
local function fails(fn, ...) return not pcall(fn, ...) end
-- fn(...) must fail with an error whose message contains needle.
local function expectError(needle, fn, ...)
    local ok, err = pcall(fn, ...)
    assert(not ok, "no error")
    assert(tostring(err):find(needle, 1, true), tostring(err))
end
-- mc.execute(cmd) must succeed and return expected.
local function execOk(cmd, expected)
    local ok, res = mc.execute(cmd)
    assert(ok and res == expected, tostring(res))
end

-- Пакеты (smoke/packages): грузятся до обычных скриптов, зависимости первыми, на каждой перезагрузке заново.
step("packages: order and pkg: require", function()
    assert(rawget(_G, "SMOKE_PKG_ORDER") == "alpha,beta,", tostring(rawget(_G, "SMOKE_PKG_ORDER")))
    local beta = require("pkg:smoke_beta")
    assert(beta.alpha == "alpha" and beta.helper == "helper-of-beta" and beta.same)
    assert(require("pkg:smoke_alpha") == require("pkg:smoke_alpha"))
end)
step("packages: namespaces are closed", function()
    expectError("unknown namespace", require, "smoke:thing")
    expectError("not installed", require, "pkg:smoke_missing")
    expectError("plugin 'smoke_missing' is not installed", require, "ext:smoke_missing")
end)

step("runtime void worlds: identity, isolated blocks, and stale aliases", function()
    local a, b = mc.worlds.create(), mc.worlds.create()
    local alias = mc.world(a.id)
    assert(a.id ~= b.id and alias.id == a.id)
    local p = vec(2, 64, 2)
    assert(b:getBlock(p) == "minecraft:air")
    a:setBlock(p, "minecraft:gold_block")
    assert(alias:getBlock(p) == "minecraft:gold_block" and b:getBlock(p) == "minecraft:air")
    local ok, why = mc.world("minecraft:overworld"):close()
    assert(ok == nil and why == "not_managed")
    assert(a:close() and alias:close())
    assert(not pcall(function() return alias:getBlock(p) end))
    assert(b:close())
end)

-- команды и поведения регистрируются только при загрузке скрипта
register { "smokecmd", anySource = true, run = function(ctx) mc.data.smoke_cmd_ran = true end }
mc.registerBehaviour("smoke_ai", function(self, state) end)
register { "smokechoice <m:choice=да,нет>", anySource = true, run = function(ctx) mc.data.smoke_choice = ctx.args.m end }

-- register { ... }: подкоманды, именованные ctx.args, reply/fail, алиасы, асинхронное завершение
local smokegrp = register { "smokegrp", anySource = true, aliases = { "smkg" } }
smokegrp:sub { "add <a:int(1,10)> <b:int>", description = "Add two numbers", run = function(ctx)
    mc.data.smoke_sum = ctx.args.a + ctx.args.b
    mc.data.smoke_has_player = ctx.player ~= nil
    ctx:reply("sum " .. mc.data.smoke_sum)
end }
smokegrp:sub { "opt [<n:int>]", run = function(ctx) mc.data.smoke_opt = ctx.args.n == nil and "nil" or ctx.args.n end }
smokegrp:sub { "fail", run = function(ctx) ctx:fail("smoke failure") end }
smokegrp:sub { "playeronly", anySource = false, run = function(ctx) mc.data.smoke_playeronly_ran = true end }
local smoketeam = smokegrp:sub { "team", permission = "px.smoke.team", description = "Teams" }
smoketeam:sub { "join <name:word>", permission = false, run = function(ctx) mc.data.smoke_team = ctx.args.name end }
smoketeam:sub { "leave", run = function(ctx) mc.data.smoke_team = nil end }
register { "smokeasync", anySource = true, run = function(ctx)
    require("async").sleep(2)
    mc.data.smoke_async = "resumed"
    ctx:fail("smoke late failure")
end }
register { "smokesuggest <kit:word>", anySource = true,
    suggest = { kit = function(ctx) return { "a", "b" } end }, run = function() end }

-- A run-less group with an argument whose only child is another run-less group: nothing under it ever registers an
-- entry, so the generated help is the only entry that creates the argument node. `CommandRegistrar.finish` must give
-- it the handle's own types, or the trie throws `NoSuchElementException` and no script command is registered at all.
local smokearena = register { "smokearena <id:int>", anySource = true }
smokearena:sub { "lobby" }

-- ошибки регистрации: бросаются при загрузке, ничего не регистрируют
local function registerFails(what, needle, tbl)
    step("register error: " .. what, function() expectError(needle, register, tbl) end)
end
registerFails("unknown type", "Unknown argument type", { "smokebad <a:nope>", run = function() end })
registerFails("bad range", "min greater than max", { "smokebad <a:int(5,1)>", run = function() end })
registerFails("required after optional", "cannot follow optional", { "smokebad [<a:int>] <b:int>", run = function() end })
registerFails("literal after text", "text argument", { "smokebad <a:text> tail", run = function() end })
registerFails("duplicate arg name", "more than once", { "smokebad <a:int> <a:int>", run = function() end })
registerFails("unknown field", "unknown field", { "smokebad", runn = function() end })
registerFails("reserved alias", "reserved", { "smokeatomic x", aliases = { "stop" }, run = function() end })
registerFails("reserved alias on a group", "reserved", { "smokeatomic2", aliases = { "stop" } })
registerFails("literal with an argument's name", "same name", { "smokegrp <add:int>", run = function() end })
registerFails("bad argument name", "must match", { "smokebad <my arg:int>", run = function() end })
registerFails("bad literal", "Literal", { "smokebad a>b", run = function() end })
registerFails("permission true", "permission", { "smokebad", permission = true, run = function() end })
registerFails("permission empty", "permission", { "smokebad", permission = "", run = function() end })
registerFails("choice with suggest", "choice", { "smokebad <m:choice=a,b>", suggest = { m = { "a" } }, run = function() end })
registerFails("too many variants", "expands to more", {
    "smokebad <a:choice=1,2,3,4,5,6,7,8,9,10,11,12> <b:choice=1,2,3,4,5,6,7,8,9,10,11,12>", run = function() end })
step("register error: sub under optional arguments", function()
    local opt = register { "smokeoptparent [<n:int>]", anySource = true, run = function() end }
    expectError("optional", function() opt:sub { "x", run = function() end } end)
end)
step("register error: old positional form", function()
    expectError("takes", register, "smokebad", function() end)
end)
step("register error: aliases on a subcommand", function()
    expectError("aliases", function() smokegrp:sub { "x", aliases = { "y" } } end)
end)
register { "smokeclash <a:int>", anySource = true, run = function() end }
registerFails("argument type clash between registrations", "both", { "smokeclash <a:word>", run = function() end })
registerFails("other argument name at one position", "already takes", { "smokeclash <b:int>", run = function() end })
registerFails("same full path twice", "already registered", { "smokeclash <a:int>", run = function() end })
step("register error: two suggest sources on a shared node", function()
    register { "smokeshare <k:word> one", anySource = true, suggest = { k = { "a" } }, run = function() end }
    expectError("suggestions from two", register, { "smokeshare <k:word> two", suggest = { k = { "b" } }, run = function() end })
end)

-- Частицы: particle(), world:emit/emitMany и core:particles.
local function particlePhase(w)
    local p
    step("particle: id", function()
        p = particle("end_rod")
        assert(p.id == "minecraft:end_rod", tostring(p.id))
    end)
    step("particle: data", function() particle("dust", { color = { 255, 0, 0 }, scale = 2 }) end)
    step("emit: options", function() w:emit(p, vec(0, 80, 0), { count = 3, spread = 0.5, speed = 0.1, alwaysShow = true }) end)
    step("emit: spread as vec", function() w:emit(p, vec(0, 80, 0), { count = 2, spread = vec(1, 2, 3) }) end)
    step("emit: velocity", function() w:emit(p, vec(0, 80, 0), { velocity = vec(0, 1, 0) }) end)
    step("emit: empty viewers", function() w:emit(p, vec(0, 80, 0), { viewers = {} }) end)
    step("emitMany", function() w:emitMany(p, { vec(0, 80, 0), vec(1, 80, 0) }) end)
    step("particle: unknown id", function() assert(fails(particle, "typo")) end)
    step("particle: data required", function() assert(fails(particle, "dust")) end)
    step("emit: id string rejected", function() assert(fails(function() w:emit("end_rod", vec(0, 80, 0)) end)) end)
    step("emit: velocity with count", function()
        assert(fails(function() w:emit(p, vec(0, 80, 0), { velocity = vec(0, 1, 0), count = 2 }) end))
    end)
    step("emit: count 0", function() assert(fails(function() w:emit(p, vec(0, 80, 0), { count = 0 }) end)) end)
    step("emit: bad viewers", function() assert(fails(function() w:emit(p, vec(0, 80, 0), { viewers = { 1 } }) end)) end)
    step("emit: unknown option", function() assert(fails(function() w:emit(p, vec(0, 80, 0), { bogus = 1 }) end)) end)

    local fx = require "core:particles"
    local h
    step("fx: play", function()
        h = fx.play(fx.wait(2), { at = vec(0, 80, 0), world = w })
        assert(not h.done, "done immediately")
        mc.schedule(6, function()
            step("fx: finished", function() assert(h.done, "not done after 6 ticks") end)
        end)
    end)
    step("fx: loop stop", function()
        local loop = fx.play(fx.loop(fx.circle { particle = p }), { at = vec(0, 80, 0), world = w })
        assert(loop:stop() == true)
        assert(loop.done)
    end)
end

-- Модель событий: таблица события, приоритеты, проверка имён, свои события, отмена (в том числе падением
-- обработчика), watchdog.
local function eventPhase(w)
    local order, got = {}, nil
    local ids = {
        mc.on("entity.spawn", function(e) order[#order + 1] = "low"; got = e end, { priority = "low" }),
        mc.on("entity.spawn", function(e) order[#order + 1] = "high" end, { priority = "high" }),
    }
    local pig
    step("events: spawn passes an event table", function()
        pig = w:spawn("minecraft:pig", vec(6, 80, 6), {})
        assert(got and got.name == "entity.spawn" and got.entity, "no event table")
    end)
    step("events: priority order", function() assert(order[1] == "high" and order[2] == "low", table.concat(order, ",")) end)
    for _, id in ipairs(ids) do mc.off(id) end

    local function hurtWith(handler)
        local id = mc.on("entity.hurt", handler)
        local before = pig.health
        pig:damage(1)
        mc.off(id)
        return before, pig.health
    end
    step("events: e:cancel() stops the damage", function()
        local before, after = hurtWith(function(e) e:cancel("test") end)
        assert(after == before, before .. " -> " .. after)
    end)
    step("events: a failing handler cancels the event", function()
        local before, after = hurtWith(function(e) error("smoke: expected failure") end)
        assert(after == before, before .. " -> " .. after)
    end)
    step("events: no handler, damage applies", function()
        local before = pig.health
        pig:damage(1)
        assert(pig.health < before, "damage not applied")
    end)
    -- e.amount is writable; the value read back after dispatch is the damage (<= 0 drops the hit)
    local function hurtAmount(handler, dmg)
        local mob = w:spawn("minecraft:pig", vec(7, 80, 7), {})
        local id = mc.on("entity.hurt", handler)
        local before = mob.health
        mob:damage(dmg)
        mc.off(id)
        local taken = before - mob.health
        mob:remove()
        return taken
    end
    step("events: hurt amount halved", function()
        local taken = hurtAmount(function(e) e.amount = e.amount / 2 end, 4)
        assert(math.abs(taken - 2) < 0.01, "took " .. taken)
    end)
    step("events: hurt amount 0 is a cancel", function()
        local taken = hurtAmount(function(e) e.amount = 0 end, 4)
        assert(taken == 0, "took " .. taken)
    end)
    step("events: later handlers see the updated amount", function()
        local seen
        local id = mc.on("entity.hurt", function(e) seen = e.amount end, { priority = "low" })
        local taken = hurtAmount(function(e) e.amount = 3 end, 4)
        mc.off(id)
        assert(seen == 3 and math.abs(taken - 3) < 0.01, tostring(seen) .. " / " .. taken)
    end)
    step("item data: round trip", function()
        local item = mc.createItem("minecraft:stick", { data = { flag = true, off = false, n = 7, d = 1.5, s = "x",
            list = { 1, 2, "three" }, nested = { a = { b = { true } } } } })
        assert(item:getData("flag") == true and item:getData("off") == false, "bool")
        assert(item:getData("n") == 7 and item:getData("d") == 1.5 and item:getData("s") == "x", "scalars")
        local l = item:getData("list")
        assert(#l == 3 and l[1] == 1 and l[3] == "three", "list")
        assert(item:getData("nested").a.b[1] == true, "nested")
        assert(item:getData("missing") == nil, "missing")
        item:setData("n", nil)
        assert(item:getData("n") == nil, "removed")
        item:setData("t", { k = { 1.5 } })
        assert(item:getData("t").k[1] == 1.5, "set table")
    end)
    step("item data: live on equipment, setItem persists", function()
        local z = w:spawn("minecraft:zombie", vec(8, 80, 8), {})
        z.mainhand = mc.createItem("minecraft:stick", { data = { id = 1 } })
        local live = z.mainhand
        live:setData("id", 2)
        assert(z.mainhand:getData("id") == 2, "wrapper is not live")
        local copy = live:copy()
        copy:setData("id", 3)
        assert(z.mainhand:getData("id") == 2, "copy leaked")
        z.mainhand = copy
        assert(z.mainhand:getData("id") == 3, "setItem lost data")
        z:remove()
    end)
    step("components: generic round trip", function()
        local item = mc.createItem("minecraft:stick")
        item:setComponent("minecraft:max_stack_size", 16)
        assert(item:getComponent("minecraft:max_stack_size") == 16, "int")
        item:setComponent("enchantment_glint_override", true)
        assert(item:getComponent("minecraft:enchantment_glint_override") == true, "bool")
        item:setComponent("minecraft:lore", { "a", "b" })
        local l = item:getComponent("minecraft:lore")
        assert(type(l) == "table" and #l == 2, "list")
        item:setComponent("minecraft:lore", {})
        assert(#item:getComponent("minecraft:lore") == 0, "empty list")
        item:removeComponent("minecraft:lore")
        assert(item:getComponent("minecraft:lore") == nil, "removed")
        item:setComponent("minecraft:max_stack_size", nil)
        assert(item:getComponent("minecraft:max_stack_size") == 64 or item:getComponent("minecraft:max_stack_size") == nil, "nil")
        item:removeComponent("minecraft:max_stack_size")
        assert(item:getComponent("minecraft:max_stack_size") == nil, "explicit removal masks the default")
        item:resetComponent("minecraft:max_stack_size")
        assert(item:getComponent("minecraft:max_stack_size") == 64, "reset restores the default")
        assert(fails(function() item:getComponent("minecraft:nope") end), "unknown id")
        expectError("max_stack_size", item.setComponent, item, "minecraft:max_stack_size", "x")
    end)
    step("components: createItem components and shortcuts", function()
        local item = mc.createItem("minecraft:stick", {
            item_model = "minecraft:diamond", tooltip_style = "pxrp:fancy", rarity = "epic", item_name = "Rod",
            glint = true, max_stack_size = 8, use_cooldown = { seconds = 1.5, group = "pxrp:rod" },
            custom_model = { floats = { 1, 2.5 }, flags = { true, false }, strings = { "s" }, colors = { 16711680 } },
            components = { ["minecraft:max_damage"] = 100 },
        })
        assert(item.item_model == "minecraft:diamond", tostring(item.item_model))
        assert(item.tooltip_style == "pxrp:fancy" and item.rarity == "epic" and item.item_name == "Rod", "strings")
        assert(item.glint == true and item.max_stack_size == 8, "glint/max")
        assert(item.use_cooldown.seconds == 1.5 and item.use_cooldown.group == "pxrp:rod", "cooldown")
        local m = item.custom_model
        assert(#m.floats == 2 and m.floats[2] == 2.5 and m.flags[1] == true and m.flags[2] == false, "cmd lists")
        assert(m.strings[1] == "s" and m.colors[1] == 16711680, "cmd strings/colors")
        assert(item.custom_model_data == 1, "first float")
        assert(item:getComponent("minecraft:max_damage") == 100, "components table")
        item.glint = nil
        assert(item.glint == nil, "glint reset")
        item.use_cooldown = nil
        assert(item.use_cooldown == nil, "cooldown removed")
        item.custom_model = nil
        assert(item.custom_model == nil, "cmd removed")
        item.item_model = nil
        assert(item.item_model == "minecraft:stick", "model reset to default: " .. tostring(item.item_model))
        assert(fails(function() item.use_cooldown = { seconds = 0 } end), "zero seconds")
    end)
    step("text: component table", function()
        local s = mc.decodeText({ text = "x", font = "pxrp:hud", color = "#FF0000", shadow_color = "#80000000",
            bold = true, extra = { { text = "y", shadow_color = 0 }, "z" } })
        assert(s == "xyz", s)
        assert(mc.decodeText("plain") == "plain", "string")
    end)
    step("text: invalid table is an error", function()
        expectError("decodeText", mc.decodeText, { text = "x", color = "not a colour", bold = "yes" })
        assert(fails(mc.decodeText, 5), "number accepted")
    end)
    step("world: isSolid / isPassable / hasBlockTag / breakBlock / setBreakProgress", function()
        local p = vec(20, 90, 20)
        w:setBlock(p, "minecraft:stone")
        assert(w:isSolid(p) and not w:isPassable(p), "stone")
        w:setBlock(p, "minecraft:air")
        assert(not w:isSolid(p) and w:isPassable(p), "air")
        w:setBlock(p, "minecraft:ladder")
        assert(w:hasBlockTag(p, "minecraft:climbable") and w:hasBlockTag(p, "#climbable"), "ladder tag")
        assert(not w:hasBlockTag(p, "minecraft:leaves"), "ladder is not leaves")
        w:setBlock(p, "minecraft:stone")
        w:setBreakProgress(p, 5)
        w:setBreakProgress(p, nil)
        assert(fails(function() w:setBreakProgress(p, 10) end), "stage 10")
        assert(w:breakBlock(p, { drops = false }) == true, "break")
        assert(w:getBlock(p) == "minecraft:air", "not air after break")
        assert(w:breakBlock(p) == false, "air breaks to false")
        w:setBlock(p, "minecraft:dirt")
        assert(w:breakBlock(p, { effects = false }) and w:getBlock(p) == "minecraft:air", "quiet break")
    end)
    step("entity: onGround", function()
        local pig = w:spawn("minecraft:pig", vec(24, 200, 24), {})
        assert(pig.onGround == false, "falling pig is on the ground")
        pig:remove()
    end)
    step("events: builtin names cannot be emitted", function() assert(fails(mc.emit, "entity.spawn")) end)
    step("events: a pre-1.0 name is an error", function()
        expectError("Did you mean 'entity.spawn'", mc.on, "entity_spawn", function() end)
    end)
    step("events: a custom name without a namespace is an error", function()
        expectError("must be namespaced", mc.on, "smoke_custom", function() end)
        assert(fails(mc.emit, "smoke_custom"), "emit accepted it")
    end)
    step("events: a namespaced custom event round-trips", function()
        local seen
        local id = mc.on("smoke:custom", function(a, b) seen = a .. b end)
        assert(mc.emit("smoke:custom", "x", 1) == true, "emit reported a cancel")
        mc.off(id)
        assert(seen == "x1", tostring(seen))
    end)
    step("events: region:on follows the same name rule", function()
        local r = w:createRegion(vec(20, 70, 20), vec(24, 74, 24))
        r:off(r:on("enter", function() end))
        r:off(r:on("smoke:custom", function() end))
        expectError("unknown event 'entity_enter'", r.on, r, "entity_enter", function() end)
        assert(fails(r.on, r, "smoke_custom", function() end), "bare custom name accepted")
        r:destroy()
    end)
    step("events: region:emit is local, positional and cancellable", function()
        local r = w:createRegion(vec(20, 70, 20), vec(24, 74, 24))
        local other = w:createRegion(vec(30, 70, 30), vec(34, 74, 34))
        local calls, otherCalls, globalCalls = {}, 0, 0
        local gid = mc.on("smoke:ping", function() globalCalls = globalCalls + 1 end)
        other:on("smoke:ping", function() otherCalls = otherCalls + 1 end)
        r:on("smoke:ping", function(a, b) calls[#calls + 1] = "low" end)
        r:on("smoke:ping", function(a, b)
            calls[#calls + 1] = "high:" .. tostring(a) .. "," .. tostring(b)
            return false
        end, { priority = "high" })
        r:on("smoke:ping", function() calls[#calls + 1] = "audit" end, { priority = "lowest", receiveCancelled = true })
        local ok, err = pcall(function() return r:emit("smoke:ping", "x", 2) end)
        mc.off(gid)
        assert(ok, tostring(err))
        assert(err == false, "emit returned " .. tostring(err))
        assert(table.concat(calls, "|") == "high:x,2|audit", table.concat(calls, "|"))
        assert(otherCalls == 0 and globalCalls == 0, "leaked to " .. otherCalls .. "/" .. globalCalls)
        assert(other:emit("smoke:quiet") == true, "no handlers must return true")
        assert(fails(r.emit, r, "enter"), "built-in name accepted")
        assert(fails(r.emit, r, "smoke_ping"), "bare name accepted")
        other:destroy()
        r:destroy()
        assert(fails(r.emit, r, "smoke:ping"), "emit after destroy accepted")
    end)
    pig:remove()

    step("ignis: /ignis status", function() assert(mc.execute("ignis status"), "command failed") end)

    -- A cycle in a task must not hold the server: the watchdog stops it, and the next task still runs.
    mc.schedule(1, function() while true do end end)
    mc.schedule(2, function() step("watchdog: runaway task was stopped", function() end) end)
end

-- Диалоги: библиотека грузится, сырой API на месте (показ требует игрока, поэтому только наличие и ошибки).
local function dialogPhase()
    step("dialog: library loads", function()
        local dialog = require "core:dialog"
        assert(type(dialog.show) == "function" and type(dialog.button) == "function")
        assert(fails(dialog.show, nil, { title = "x" }), "show without a player")
    end)
    step("dialog: warn", function() mc.warn("smoke", "expected warning") end)

    -- Every shape the library can emit must decode through the vanilla codec (no player needed).
    local n = 0
    local fake = { uuid = "smoke-dialog", name = "smoke" }
    function fake:showDialog(spec) mc.decodeDialog(spec); n = n + 1 end
    function fake:closeDialog() end
    function fake:runCommand() return true, 1 end
    local dialog = require "core:dialog"
    local function ok(name, spec)
        step("dialog shape: " .. name, function() dialog.show(fake, spec) end)
    end
    local noop = function() end
    local item = mc.createItem("minecraft:diamond_sword", { name = "S" })
    local inputs = {
        dialog.text("t", "T", { max = 10, initial = "x", width = 200 }),
        dialog.text("ml", "ML", { max = 100, lines = 3, height = 60 }),
        dialog.text("hl", "HL", { hideLabel = true }),
        dialog.number("n", "N", 0, 10, { step = 2, initial = 4, format = "options.generic_value", width = 150 }),
        dialog.number("n2", "N2", 0, 1),
        dialog.option("o", "O", { { "a", "A" }, { "b", "B" } }, { initial = "b", width = 100, hideLabel = true }),
        dialog.bool("b", "B", { initial = true }),
        dialog.bool("b2", "B2"),
    }
    local body = { "text", dialog.item(item, "desc", { tooltip = false, decorations = false, width = 32, height = 32 }),
        dialog.item("minecraft:apple"), dialog.item(item) }
    ok("notice, no buttons", { title = "t" })
    ok("notice, no buttons + inputs/body", { title = "t", externalTitle = "e", body = body, inputs = inputs })
    ok("notice, one button, no escape", { title = "t", canEscape = false, buttons = { dialog.button("b", noop) } })
    ok("one button + escape", { title = "t", buttons = { dialog.button("b", noop, { tooltip = "tip", width = 120 }) } })
    ok("one button + inputs", { title = "t", inputs = inputs, body = body, buttons = { dialog.button("b", noop) } })
    ok("many buttons, columns", { title = "t", columns = 2, buttons = {
        dialog.button("a", noop, { after = "keep" }), dialog.button("b", noop, { after = "close" }),
        dialog.command("c", "say hi"), dialog.link("l", "https://example.com"), dialog.copy("y", "text") } })
    ok("all wait", { title = "t", buttons = { dialog.button("a", noop), dialog.command("b", "say hi") } })
    ok("all keep", { title = "t", buttons = { dialog.button("a", noop, { after = "keep" }) , dialog.button("b", noop, { after = "keep" }) } })
    ok("all close", { title = "t", buttons = { dialog.button("a", noop, { after = "close" }), dialog.button("b", noop, { after = "close" }) } })
    ok("no escape, many buttons + inputs", { title = "t", canEscape = false, inputs = inputs, buttons = {
        dialog.button("a", noop), dialog.link("l", "https://example.com") } })
    ok("link only", { title = "t", canEscape = false, buttons = { dialog.link("l", "https://example.com") } })
    local icon = dialog.sprite("minecraft:item/diamond")
    ok("rich button labels: sprite + text, tooltip component, colors", { title = "t", columns = 2, buttons = {
        dialog.button({ text = "", extra = { icon, " Buy" } }, noop, { tooltip = { text = "tip", color = "#ffaa00" } }),
        dialog.command({ text = "", extra = { icon, " Run" } }, "say hi"),
        dialog.link({ text = "Rules", color = "gold", extra = { dialog.sprite("minecraft:block/stone", "minecraft:blocks") } }, "https://example.com") } })
    ok("rich title", { title = { text = "T", bold = true, extra = { icon } }, buttons = { dialog.button("b", noop) } })
    step("dialog: raw rejects bad type", function() assert(fails(mc.decodeDialog, { type = "minecraft:nonsense", title = "x" })) end)
    step("dialog: a sprite without an id is rejected by the codec", function()
        assert(fails(dialog.show, fake, { title = "t", buttons = { dialog.button({ type = "object", atlas = "minecraft:items" }, noop) } }))
    end)
    step("dialog: shapes shown", function() assert(n == 13, n) end)
end

-- Виртуальные дисплеи: игроков на смоук-сервере нет, поэтому пакеты клиентам не уходят; проверяются ядро, валидация,
-- Lua-обвязка и то, что reload убирает всё.
local function displayPhase(w, mob)
    local display = require "core:display"
    local before = #mc.displays()
    local persist
    step("display: spawn item/block/text/interaction", function()
        local item = w:display("item", vec(0, 90, 0), {
            item = "minecraft:stone", mode = "gui", transform = { s = 0.5, t = { 0, 1, 0 } }, glow = 0xFF0000,
            brightness = { 15, 15 }, viewRange = 0.5, interp = 3, teleport = 2, billboard = "center", shadow = { 1, 0.5 },
        })
        local blk = w:display("block", vec(2, 90, 0), { block = "minecraft:oak_stairs[facing=north]", viewers = "manual" })
        local txt = w:display("text", vec(4, 90, 0), {
            text = "§cHi", background = 0x80000000, opacity = 200, align = "left", textShadow = true, seeThrough = true,
            lineWidth = 120, size = { 1, 1 }, billboard = "center",
        })
        local hit = w:display("interaction", vec(6, 90, 0), { hitbox = { w = 1.5, h = 2, responsive = true } })
        assert(item.valid and blk.valid and txt.valid and hit.valid)
        assert(item.kind == "item" and hit.kind == "interaction")
        local ids = {}
        for _, d in ipairs({ item, blk, txt, hit }) do assert(type(d.id) == "number" and not ids[d.id]); ids[d.id] = true end
        assert(item.pos.y == 90 and txt.pos.x == 4)
        hit:onClick(function(player, hand) end)
        hit:onAttack(function(player) end)
        assert(#mc.displays() == before + 4, #mc.displays())
        item:set { opacity = nil, transform = { l = { x = 0, y = 0.7071, z = 0, w = 0.7071 } }, interp = 5 }
        item:set { transform = { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 } }
        txt:set { text = { text = "x", color = "red" }, background = 0 }
        item:moveTo(vec(1, 91, 1), 90, 10)
        assert(item.pos.x == 1 and math.abs(item.yaw - 90) < 1e-3 and math.abs(item.pitch - 10) < 1e-3)
        blk:set { viewers = {} }
        for _, d in ipairs({ item, blk, txt, hit }) do d:remove() end
        assert(not item.valid and not hit.valid)
        assert(#mc.displays() == before)
        assert(fails(item.set, item, { glow = true }), "set after remove")
    end)
    step("display: validation", function()
        assert(fails(w.display, w, "armor_stand", vec(0, 90, 0)), "bad kind")
        assert(fails(w.display, w, "block", vec(0, 90, 0), { item = "minecraft:stone" }), "item on block")
        assert(fails(w.display, w, "item", vec(0, 90, 0), { nonsense = 1 }), "unknown prop")
        assert(fails(w.display, w, "item", vec(0, 90, 0), { billboard = "diagonal" }), "bad billboard")
        assert(fails(w.display, w, "text", vec(0, 90, 0), { teleport = 60 }), "teleport range")
        assert(fails(w.display, w, "block", vec(0, 90, 0), { block = "minecraft:nonexistent_block" }), "bad block")
        assert(fails(w.display, w, "interaction", vec(0, 90, 0), { transform = { s = 1 } }), "transform on interaction")
        assert(#mc.displays() == before, "failed spawns leaked: " .. (#mc.displays() - before))
        local d = w:display("block", vec(0, 90, 0), { block = "minecraft:stone" })
        assert(fails(d.onClick, d, function() end), "onClick on a block display")
        assert(fails(d.show, d, "not a player"), "show non-player")
        d:remove(); d:remove()
    end)
    step("display: attach to a mob, detach, remove", function()
        local d = w:display("item", mob.pos, { item = "minecraft:stone", viewers = "manual" })
        d:attach(mob, vec(0, 0.5, 0))
        d:detach()
        d:attach(mob)
        d:remove()
        local k = w:display("text", mob.pos, { text = "k", dieWithHost = true })
        k:attach(mob)
        k:remove()
        assert(fails(d.attach, d, mob), "attach after remove")
        assert(fails(d.attach, d, "mob"), "attach non-entity")
    end)
    step("display: core:display helpers", function()
        local o = display.item(w, vec(0, 92, 0), "minecraft:stone", { scale = 0.4, glow = true, billboard = "center" })
        o:animate({ transform = { s = 0.8 } }, 5)
        o:spin({ 0, 1, 0 }, 40)
        o:flyTo(vec(1, 93, 1), 10)
        o:life(2)
        local bl = display.block(w, vec(0, 92, 2), "minecraft:red_concrete")
        bl:fade(3, true)
        local tx = display.text(w, vec(0, 92, 4), "§aok")
        tx:fade(3, true)
        local q = display.quad(w, vec(0, 92, 6), 0xFFFF0000, 1, 0.5)
        q:remove()
        local rig = display.group(w, vec(0, 92, 8), {
            body = { kind = "block", block = "minecraft:stone", transform = { s = 0.5 } },
            head = { kind = "item", item = "minecraft:stone", parent = "body", transform = { t = { 0, 1, 0 } } },
        })
        rig:transform({ t = { 0, 1, 0 }, l = math.quat.euler(1, 0, 0) }, 4)
        rig:node("head"):set { transform = { t = { 0, 2, 0 } } }
        rig:attach(mob, vec(0, 1, 0))
        rig:detach()
        local anim = display.timeline { loop = true, step = 4, tracks = { head = {
            { t = 0, rot = { 0, 0, 0 } }, { t = 20, rot = { 0, 1.57, 0 }, ease = "inOut" } } } }
        local play = display.play(rig, anim)
        local bar = display.bar(w, vec(0, 92, 10), { w = 1.0, h = 0.1 })
        bar:set(0.4, 5)
        bar:attach(mob, vec(0, 2.2, 0))
        assert(#mc.displays() >= before + 7)
        mc.schedule(20, function()
            step("display: scheduled sugar finished", function()
                assert(not o.valid and not bl.valid and not tx.valid, "life/fade did not remove")
                play:stop(); assert(play.done)
                rig:remove(); bar:remove()
                assert(#mc.displays() == before + 1, #mc.displays() - before)
            end)
        end)
    end)
    step("bindings: boss bar, display text and entity name follow refs", function()
        local ref, format = require "core:ref", require "core:format"
        local n, color = ref.new(1), ref.new("red")
        local bar = mc.createBossBar("x", "white", "progress")
        bar.title = format.computed("n={}", { n })
        bar.progress = function() return n:get() / 10 end
        bar.color = color
        n:set(5); color:set("green")
        assert(bar.title == "n=5", bar.title)
        assert(math.abs(bar.progress - 0.5) < 1e-6, bar.progress)
        assert(bar.color == "green", bar.color)
        bar.title = "plain"; n:set(6)
        assert(bar.title == "plain", "a plain string unbinds")
        bar:destroy(); n:set(7) -- no binding is left to run
        local before = #mc.displays()
        local d = w:display("text", vec(0, 97, 0), { text = format.computed("d={}", { n }), viewers = "manual" })
        n:set(8); d:remove(); n:set(9)
        mob.customName = format.computed("hp {}", { n })
        assert(mob.customName == "hp 9", mob.customName)
        n:set(10); assert(mob.customName == "hp 10", mob.customName)
        mob.customName = nil; n:set(11)
        assert(mob.customName == nil, "nil clears the name and unbinds")
        assert(#mc.displays() == before, "display left behind")
    end)
    step("ui3d: panel builds, reacts and removes", function()
        local ref, ui = require "core:ref", require "core:ui3d"
        local before = #mc.displays()
        local score, flag = ref.new(0), ref.new(false)
        local p = ui.panel { at = vec(0, 96, 4), facing = "north", width = 3, world = w,
                theme = { icons = { coin = { glyph = "\u{E001}", font = "minecraft:default" }, gem = { item = "minecraft:emerald" } } } } {
            ui.col { gap = 0.05, pad = 0.1,
                ui.text { id = "t", function() return "Score: " .. score:get() end },
                ui.bar { value = function() return score:get() / 10 end },
                ui.row { gap = 0.05,
                    ui.button { "+1", onClick = function() score:inc() end },
                    ui.button { "Exit", style = "danger", disabled = function() return score:get() < 10 end },
                    ui.toggle { value = flag },
                    ui.item("minecraft:apple"),
                    ui.icon "gem",
                    ui.icon { sprite = "minecraft:block/stone", atlas = "minecraft:blocks" },
                    ui.icon { head = "Steve", hat = true },
                    ui.icon { item = "minecraft:diamond", model = true },
                    ui.text { "Price: ", ui.icon "coin", ui.item "minecraft:apple", " 10" },
                },
                ui.text { id = "tpl", "Total {n}", args = { n = score } },
                ui.show(flag, ui.text("shown")),
                ui.each({ "a", "b" }, function(item) return item end, function(item) return ui.text(item) end),
            },
        }
        assert(#mc.displays() > before + 14, "panel displays missing")
        score:set(10)
        flag:set(true)
        assert(p:get("t").p.text == "Score: 10")
        assert(p:get("tpl").p.text == "Total 10", p:get("tpl").p.text)
        p:remove()
        assert(#mc.displays() == before, "panel displays left behind")
    end)
    step("ui3d: list shows the window of its scroll Ref, the scrollbar follows", function()
        local ref, ui = require "core:ref", require "core:ui3d"
        local before = #mc.displays()
        local items, offset = ref.new({ "a", "b", "c", "d", "e" }), ref.new(0)
        local p = ui.panel { at = vec(0, 96, 4), facing = "north", width = 2, world = w } {
            ui.row { gap = 0.05,
                ui.list { id = "l", rows = 2, items = items, scroll = offset,
                    render = function(item) return ui.text { id = "r" .. item, item } end },
                ui.scrollbar { id = "sb", scroll = offset, total = function() return #items:get() end, rows = 2 },
            },
        }
        assert(p:get("ra") and p:get("rb") and not p:get("rc"), "first window")
        offset:set(3)
        assert(p:get("rd") and p:get("re") and not p:get("rb"), "window moved")
        assert(offset:get() == 3, "offset clamped to the last window")
        local bar = p:get("sb").children[2].children
        assert(bar[1].p.grow == 3 and bar[3].p.grow == 0, "scrollbar spacers follow the offset")
        p:remove()
        assert(#mc.displays() == before, "list displays left behind")
    end)
    persist = w:display("text", vec(0, 95, 0), { text = "persist", viewers = "manual" })
    mc.data.smoke_display_persist = true
end

-- Сущности: чанк удерживается forceload, а проверки идут через 10 секунд, когда чанк точно принимает сущности.
local function entityPhase(w)
    particlePhase(w)
    eventPhase(w)
    dialogPhase()
    local mob
    w:setBlock(vec(0, 79, 0), "minecraft:stone")
    step("spawn", function() mob = w:spawn("minecraft:zombie", vec(0, 80, 0), {}); assert(mob) end)
    step("entity type id", function() assert(mob.type == "minecraft:zombie", mob.type) end)
    step("invulnerable", function() mob.invulnerable = true; assert(mob.invulnerable == true) end)
    step("tags", function() mob.tags.smoke = true; assert(mob.tags.smoke, "tag missing") end)
    displayPhase(w, mob)
    step("locale: floats in selectors keep the dot", function()
        assert(string.format("%.1f", 5) == "5.0", string.format("%.1f", 5))
        local sel = string.format("@e[x=%f,y=%f,z=%f,distance=..%.1f]", 0, 80, 0, 5.5)
        assert(not sel:find(",%d+,") and sel:find("distance=..5.5", 1, true), sel)
        assert(#w:getEntitiesBySelector(sel) >= 0)
    end)
    step("entity: swing", function()
        mob:swing(); mob:swing("off")
        assert(fails(mob.swing, mob, "left"), "bad hand accepted")
        local item = w:spawn("minecraft:item", vec(0, 80, 0), {})
        if item then assert(fails(item.swing, item), "non-living swing"); item:remove() end
    end)
    step("entity: rotation, gravity, noAi, scale, remove", function()
        local pig = w:spawn("minecraft:pig", vec(3, 80, 3), {})
        assert(pig, "no pig")
        pig.yaw = 90; pig.pitch = -20
        assert(math.abs(pig.yaw - 90) < 1e-3, "yaw=" .. tostring(pig.yaw))
        assert(math.abs(pig.pitch + 20) < 1e-3, "pitch=" .. tostring(pig.pitch))
        pig.noGravity = true; assert(pig.noGravity == true, "noGravity")
        pig.noAi = true; assert(pig.noAi == true, "noAi")
        pig.scale = 0.5; assert(math.abs(pig.scale - 0.5) < 1e-6, "scale=" .. tostring(pig.scale))
        pig.velocity = vec(0, 0.5, 0)
        assert(math.abs(pig.velocity.y - 0.5) < 1e-6 and pig.velocity.x == 0, "velocity=" .. tostring(pig.velocity))
        pig:remove()
        assert(pig.removed, "not removed")
    end)
    step("lightning", function() w:strike(vec(5, 80, 5)) end)
    step("registry: spawn typo", function() assert(fails(w.spawn, w, "zombi", vec(0, 80, 0))) end)
    step("registry: hologram", function() local h = w:spawnHologram(vec(0, 82, 0), "x"); assert(h); h:destroy() end)

    -- 9. голограммы
    local holo = w:spawnHologram(vec(0, 83, 0), "smoke-holo", { opacity = 200, shadow = true })
    step("hologram: options go through setters", function()
        assert(holo.opacity == 200, "opacity=" .. tostring(holo.opacity))
        assert(holo.shadow == true, "shadow")
    end)
    step("hologram: ref-bound text and lines", function()
        local ref, format = require "core:ref", require "core:format"
        local n = ref.new(1)
        local h = w:spawnHologram(vec(0, 85, 0), "x")
        h.text = format.computed("n={n}", { n = n })
        assert(h.text == "n=1"); n:set(2); assert(h.text == "n=2", h.text)
        h.lines = { "a", function() return "n" .. n:get() end }
        assert(h.text == "a\nn2", h.text); n:set(3); assert(h.text == "a\nn3", h.text)
        local seen
        h:watch(function(new) seen = new end)
        n:set(4); assert(seen == "a\nn4", tostring(seen))
        h.text = "plain"; n:set(5); assert(h.text == "plain", h.text)
        h:destroy()
    end)
    step("hologram: manager hands out the same table", function() assert(mc.holograms()[1] == holo) end)
    step("hologram: failed options leave nothing behind", function()
        local before = #mc.holograms()
        assert(fails(w.spawnHologram, w, vec(0, 84, 0), "x", { billboard = "typo" }), "typo accepted")
        assert(#mc.holograms() == before, "leaked " .. (#mc.holograms() - before))
    end)
    local woken = false
    step("async: resolve does not run the waiter inline", function()
        local async = require("async")
        local pr = async.promise()
        local co = coroutine.create(function() pr:wait(); woken = true end)
        assert(coroutine.resume(co))
        pr:resolve(1)
        assert(not woken, "waiter ran inside resolve")
    end)
    mc.schedule(2, function()
        step("async: the waiter runs from the tick", function() assert(woken, "waiter never resumed") end)
    end)
    mc.schedule(10, function()
        step("hologram: exactly one tagged display", function()
            execOk("execute if entity @e[type=text_display,tag=pxignis_hologram]", 1)
        end)
        step("hologram: text survives edit", function() holo.text = "x"; assert(holo.text == "x") end)
    end)

    -- 6. перезагрузка: ИИ моба и ванильный /reload
    step("reload: setAI", function()
        mob:setAI("smoke_ai")
        assert(mob.aiActive, "aiActive")
        assert(mob.tags["pxrp_behaviour:smoke_ai"], "tag missing")
    end)
    -- A hologram line bound to a ref stays alive until the reload; the old ref is kept in mc.data so the new state
    -- can mutate it and check that the old binding no longer runs.
    mc.schedule(20, function() -- after the tagged-display count above
        local ref = require "core:ref"
        local oldRef = ref.new(0)
        local boundHolo = w:spawnHologram(vec(0, 86, 0), "x")
        boundHolo.lines = { function()
            mc.data.smoke_bind_calls = (mc.data.smoke_bind_calls or 0) + 1
            return "n" .. oldRef:get()
        end }
        step("reload: bound hologram line follows its ref", function()
            oldRef:set(1)
            assert(boundHolo.text == "n1", boundHolo.text)
        end)
        mc.data.smoke_old_ref = oldRef
    end)
    mc.data.smoke_mob = mob.uuid
    mc.data.smoke_cmd_ran = false
    mc.schedule(40, function()
        mc.data.smoke_phase = 2
        mc.execute("ignis reload")
    end)
end

-- async.parallel: вызовы приостанавливают корутину, а yield не проходит через pcall Lua-функции,
-- поэтому каждая проверка идёт отдельной задачей с защищённым wait.
local function parallelPhase(tag, onDone)
    local async = require("async")
    local function astep(name, fn)
        step(tag .. name, fn, function(f) return async.task(f):wait(true) end)
    end
    async.task(function()
        astep("parallel: sum", function()
            local sum = async.parallel(function(n)
                local s = 0
                for i = 1, n do s = s + i end
                return s
            end)
            local r = sum(1000000)
            assert(r == 500000500000, "sum=" .. tostring(r))
        end)
        astep("parallel: frozen grid by reference", function()
            local grid = table.freeze({ 1, 2, 3, 4 })
            local size = async.parallel(function() return #grid end)
            assert(size() == 4, "size")
            assert(table.isfrozen(grid), "not frozen")
        end)
        astep("parallel: mc is unavailable", function()
            assert(fails(async.parallel, function() return mc.players end))
        end)
        astep("parallel: vector", function()
            local add = async.parallel(function(v) return v.x + v.y + v.z end)
            assert(add(vec(1, 2, 3)) == 6, "sum of components")
        end)
        if onDone then onDone() end
    end)
end

mc.on("server_start", function()
    mc.execute("forceload add 0 0")
    local w
    step("world", function() w = mc.world("overworld"); assert(w, "no world") end)
    step("time get/set", function() local t = w.time; w.time = 6000; assert(math.floor(w.time) == 6000, "time=" .. w.time); w.time = t end)
    step("weather", function()
        w.raining = false; w.thundering = false
        w.thundering = true; assert(w.raining and w.thundering, "thunder must imply rain")
        w.raining = false; assert(not w.raining and not w.thundering, "no rain, no thunder")
        w.raining = true; assert(w.raining and not w.thundering)
        w.raining = false
    end)
    step("bossbar", function() local b = mc.createBossBar("t", "red", "progress"); assert(b) end)
    step("structure-missing", function() assert(fails(mc.loadStructure, "nope:nope")) end)

    -- 1. реестры: опечатка — ошибка, а не свинья/воздух
    step("registry: fill typo keeps blocks", function()
        w:setBlock(vec(10, 80, 10), "minecraft:dirt")
        assert(fails(w.fill, w, vec(10, 80, 10), vec(11, 80, 11), "stoen"))
        assert(w:getBlock(vec(10, 80, 10)) == "minecraft:dirt")
        w:setBlock(vec(10, 80, 10), "minecraft:air")
    end)
    step("registry: setBlock typo", function() assert(fails(w.setBlock, w, vec(10, 80, 10), "stoen")) end)

    -- 4. вектор
    step("vector: zero is not shared", function()
        local a = vec(1, 1, 1)
        local z = a - a
        z.x = 5
        assert((a - a).x == 0, "ZERO shared")
        assert(vec(0, 0, 0).x == 0)
    end)
    step("vector: unknown field", function() local v = vec(1, 2, 3); assert(fails(function() v.w = 1 end)) end)
    step("vector: eq", function() assert(vec(1, 2, 3) == vec(1, 2, 3)); assert(vec(1, 2, 3) ~= vec(4, 5, 6)) end)
    step("math: quat operators and math.* helpers", function()
        local r = math.quat.axis({ 0, 1, 0 }, math.pi / 2)
        assert(math.abs((r * vec(1, 0, 0)).z + 1) < 1e-9, "quat * vec")
        assert(quat(1, 2, 3, 4).w == 4 and math.quat.mul({1, 0, 0, 0}, quat(0, 0, 0, 1)) == quat(1, 0, 0, 0))
        assert(math.abs(math.quat.slerp(math.quat.identity(), r, 0.5).y - math.sin(math.pi / 8)) < 1e-9)
        assert(math.abs(math.lerp(2, 4, 0.25) - 2.5) < 1e-9 and math.ease.outQuad(0.5) == 0.75)
        local s = math.spring(0, { target = 1 })
        for _ = 1, 100 do s:update(0.05) end
        assert(math.abs(s.value - 1) < 1e-3, "spring settles: " .. s.value)
        local d = w:display("block", vec(0, 96, 0), { block = "minecraft:stone", viewers = "manual",
            transform = { t = vec(0, 1, 0), l = quat(0, 0, 0, 1), r = math.quat.euler(0.2, 0, 0) } })
        d:remove()
    end)

    -- 7. песочница
    step("sandbox: string.dump", function() assert(string.dump == nil) end)
    step("sandbox: load b", function() assert(fails(load, "return 1", "x", "b")) end)
    step("sandbox: load binary header", function() assert(load("\27Lua", "x") == nil) end)
    step("sandbox: load t env", function() assert(load("return x", "x", "t", { x = 7 })() == 7) end)
    step("sandbox: loadStructureFile escape", function() assert(fails(mc.loadStructureFile, "../../server.properties")) end)

    -- 16. команды: choice — литералы Brigadier
    step("commands: choice option is parsed", function()
        local _, res = mc.execute("smokechoice да")
        assert(not tostring(res):find("Unknown or incomplete"), tostring(res))
    end)
    step("commands: choice rejects other words", function()
        local ok, res = mc.execute("smokechoice maybe")
        assert(not ok and tostring(res):find("Incorrect argument"), tostring(res))
    end)

    -- 16b. register { ... }: ctx.args, подкоманды, алиасы, fail, консоль и игрок
    step("commands: sub with named args and a range", function()
        execOk("smokegrp add 3 4", 1)
        assert(mc.data.smoke_sum == 7, tostring(mc.data.smoke_sum))
        assert(mc.data.smoke_has_player == false, "anySource command got a player")
    end)
    step("commands: range rejects out of bounds", function()
        local ok = mc.execute("smokegrp add 11 4")
        assert(not ok)
    end)
    step("commands: optional arg is nil when omitted", function()
        mc.execute("smokegrp opt")
        assert(mc.data.smoke_opt == "nil", tostring(mc.data.smoke_opt))
        mc.execute("smokegrp opt 5")
        assert(mc.data.smoke_opt == 5, tostring(mc.data.smoke_opt))
    end)
    step("commands: nested subcommand", function()
        mc.execute("smokegrp team join red")
        assert(mc.data.smoke_team == "red", tostring(mc.data.smoke_team))
    end)
    step("commands: alias is an extra root, also for subcommands", function()
        mc.data.smoke_sum = nil
        execOk("smkg add 1 2", 1)
        assert(mc.data.smoke_sum == 3, tostring(mc.data.smoke_sum))
    end)
    step("commands: ctx:fail gives result 0 without a script error", function()
        execOk("smokegrp fail", 0)
    end)
    step("commands: players-only command refuses a source without a player", function()
        execOk("smokegrp playeronly", 0)
        assert(not mc.data.smoke_playeronly_ran, "ran without a player")
    end)
    step("commands: a handle without run lists its subcommands", function()
        execOk("smokegrp", 1)
    end)
    step("commands: run-less group with arguments does not abort registration", function()
        -- Nothing below `smokearena` registers an entry, so its help is the only registration creating the `id`
        -- node. Without the handle's types the trie threw NoSuchElementException out of `finish`, and the
        -- `registerAll()` after it never ran: every script command was gone. A sibling command still resolving is
        -- the observable half; the help node itself stays hidden (`grantsVisibility = false`).
        execOk("smokecmd", 1)
    end)
    step("commands: choice argument is in ctx.args", function()
        mc.execute("smokechoice да")
        assert(mc.data.smoke_choice == "да", tostring(mc.data.smoke_choice))
    end)
    step("register after load is rejected", function()
        expectError("can only be called while scripts load", register, { "smokelate", run = function() end })
        expectError("can only be called while scripts load", function() smokegrp:sub { "late", run = function() end } end)
    end)
    step("commands: failed registration left nothing behind", function()
        local ok, res = mc.execute("smokeatomic x")
        assert(not ok and tostring(res):find("Unknown", 1, true), tostring(res))
    end)
    step("commands: async handler resumes", function()
        execOk("smokeasync", 1)
        mc.schedule(10, function()
            step("commands: async handler finished and ctx:fail after the yield is not a script error", function()
                assert(mc.data.smoke_async == "resumed", tostring(mc.data.smoke_async))
            end)
        end)
    end)

    mc.schedule(200, function() entityPhase(w) end)
    -- 17. строгие глобальные: чтение необъявленного — ошибка, rawget — проба
    step("strict globals: undefined read fails", function() assert(fails(function() return smoke_undefined_global end)) end)
    step("strict globals: rawget probe", function() assert(rawget(_G, "smoke_undefined_global") == nil) end)
    step("builtin modules load", function() for _, m in ipairs({ "format", "simple", "chestgui", "items", "display" }) do require("core:" .. m) end end)

    parallelPhase("")
    print("[SMOKE] done")
end)

mc.on("init", function()
    local phase = mc.data.smoke_phase
    if phase == 2 then
        step("display: reload removes every display", function()
            assert(mc.data.smoke_display_persist, "display phase never ran")
            assert(#mc.displays() == 0, #mc.displays() .. " displays survived the reload")
        end)
        step("reload: ai survives /ignis reload", function()
            local mob = mc.getEntity(mc.data.smoke_mob)
            local _, zombies = mc.execute("execute if entity @e[type=zombie]")
            assert(mob, "mob gone (zombies in world: " .. tostring(zombies) .. ", id " .. tostring(mc.data.smoke_mob) .. ")")
            assert(mob.aiActive, "aiActive false after reload")
            assert(mob.tags["pxrp_behaviour:smoke_ai"], "tag lost")
        end)
        step("reload: bindings of the old state no longer run", function()
            local old = mc.data.smoke_old_ref
            assert(old, "the old ref was not kept")
            assert(require("core:ref").isRef(old) and old:peek() == 1, "the old ref did not survive the reload as a ref")
            local before = mc.data.smoke_bind_calls
            assert(before and before > 0, "binding never ran")
            old:set(99)
            assert(old:peek() == 99, "the change on the old ref is not observable")
            assert(mc.data.smoke_bind_calls == before, "old binding ran after the reload")
            assert(#mc.holograms() == 0, "holograms survived the reload")
        end)
        -- The next reload cancels pending async work, so it waits for this phase (each check takes several ticks).
        mc.data.smoke_phase = 3
        parallelPhase("reload 1: ", function() mc.schedule(5, function() mc.execute("reload") end) end)
    elseif phase == 3 then
        mc.data.smoke_phase = nil
        -- init стреляет до registerAll(): команды проверяем на следующих тиках
        mc.schedule(5, function()
            step("reload: vanilla /reload re-registers commands", function()
                local _, res = mc.execute("smokecmd")
                -- команда зарегистрирована (источник консоль, поэтому она отвечает «нужен игрок»), а не «Unknown»
                assert(not tostring(res):find("Unknown or incomplete"), "command missing: " .. tostring(res))
            end)
            step("reload: ai survives vanilla /reload", function()
                local m = mc.getEntity(mc.data.smoke_mob)
                assert(m and m.aiActive, "aiActive false")
            end)
            parallelPhase("reload 2: ")
            print("[SMOKE] all done")
        end)
    end
end)
