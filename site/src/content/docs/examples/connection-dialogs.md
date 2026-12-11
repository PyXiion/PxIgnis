---
title: Connection Dialogs
description: Collect whitelist applications, ask a join challenge, or let players choose an RPG race before entering the world.
---

These scripts use [`player.connect`](/reference/events#event-reference) and [`core:dialog`](/libraries/dialog#before-joining-the-world).
Try each example in its own `.lua` file under `config/ignis/`. If you combine them, choose the first dialog in one
handler and open the next screen from a button callback.

## Whitelist applications

Leave the vanilla whitelist disabled. Minecraft checks it before configuration, so an unlisted player is disconnected
before the application can open. Use online mode if approvals should follow authenticated Minecraft accounts.

```lua
local dialog = require "core:dialog"

mc.data.applications = mc.data.applications or {}
local applications = mc.data.applications

mc.on("player.connect", function(e)
    local conn = e.connection
    local entry = applications[conn.uuid]
    if entry and entry.approved then return end
    if entry then
        e:cancel("Your application is awaiting review.")
        return
    end

    dialog.show(conn, {
        title = "Apply to join",
        inputs = { dialog.text("intro", "Tell us about yourself", { max = 200, lines = 3 }) },
        buttons = {
            dialog.button("Submit", function(conn, values)
                applications[conn.uuid] = { name = conn.name, intro = values.intro }
                conn:kick("Application submitted. Reconnect after approval.")
            end),
        },
    })
end)

local review = register {
    "applications",
    permission = "px.applications.review",
}

review:sub {
    "pending",
    anySource = true,
    run = function(ctx)
        for uuid, entry in pairs(applications) do
            if not entry.approved then
                ctx:reply(entry.name .. " (" .. uuid .. "): " .. entry.intro)
            end
        end
    end,
}

local function suggestApplicants(ctx)
    local prefix = ctx.typed:lower()
    local matches = {}
    for uuid, entry in pairs(applications) do
        if not entry.approved and
            (uuid:sub(1, #prefix) == prefix or entry.name:lower():sub(1, #prefix) == prefix) then
            matches[#matches + 1] = uuid
        end
    end
    table.sort(matches)
    return matches
end

review:sub {
    "approve <applicant:uuid>",
    anySource = true,
    suggest = { applicant = suggestApplicants },
    run = function(ctx)
        local entry = applications[ctx.args.applicant]
        if not entry then ctx:fail("Application not found.") end
        entry.approved = true
        ctx:reply("Approved " .. entry.name)
    end,
}
-- An approved applicant reconnects and enters the world without seeing the form.
```

Run `applications pending` from the server console or `/applications pending` as an operator. Use Tab after
`/applications approve` to complete a pending UUID. Start typing the applicant's name or UUID to narrow the list.
Staff can review and approve while the applicant is offline.

For UUID-only completion, pass a list or a `Ref` of UUIDs as the suggestion source. PxIgnis filters those sources
by the typed prefix automatically. This example uses a function to match player names as well as UUIDs.
See [command suggestions](/reference/commands-api#suggestions).

## CAPTCHA-style join challenge

Show a fresh arithmetic question each time someone connects. This is a lightweight interaction check that automated
clients can solve.

```lua
local dialog = require "core:dialog"
local format = require "core:format"
local question = format("What is {a} + {b}?")

mc.on("player.connect", function(e)
    local a, b = math.random(2, 9), math.random(2, 9)

    dialog.show(e.connection, {
        title = "Quick join check",
        body = { question({ a = a, b = b }) },
        inputs = { dialog.text("answer", "Answer", { max = 2 }) },
        buttons = {
            dialog.button("Check", function(conn, values)
                if tonumber(values.answer) ~= a + b then
                    conn:kick("Incorrect answer. Reconnect to try another question.")
                end
            end),
        },
    })
end)
-- A correct answer continues into the world.
```

## First-join RPG race selection

Store the chosen race before world entry. Give the player their starter item in `player.join`, when the inventory is
available.

```lua
local dialog = require "core:dialog"

local races = {
    { "dwarf", "Dwarf — stone pickaxe" },
    { "elf", "Elf — bow" },
    { "human", "Human — shield" },
}
local starterItems = {
    dwarf = "minecraft:stone_pickaxe",
    elf = "minecraft:bow",
    human = "minecraft:shield",
}

mc.on("player.connect", function(e)
    local conn = e.connection
    if conn.data.race then return end

    dialog.show(conn, {
        title = "Choose your race",
        inputs = { dialog.option("race", "Race", races) },
        buttons = {
            dialog.button("Confirm", function(conn, values)
                conn.data.race = values.race
            end),
        },
    })
end)

mc.on("player.join", function(e)
    local player = e.player
    local race = player.data.race
    if not race or player.data.raceKitGranted then return end

    player:give(starterItems[race])
    player.data.raceKitGranted = true
end)
-- The player keeps their race and receives the starter item once.
```

## More ideas

- **Rules by revision.** Save the revision a player accepts and show the rules when it differs from the server's current revision.
- **Language selection.** Offer the client's `connection.locale` as a starting choice and save the player's preferred language.
- **Faction invites.** Show a dialogue only when the UUID has a pending invite, then save the choice before `player.join` builds the player's faction UI.
