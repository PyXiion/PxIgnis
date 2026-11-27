export type LessonDemo =
  | { kind: "command"; input: string }
  | { kind: "event"; name: string; payload?: Record<string, unknown> };

export interface Lesson {
  id: string;
  title: string;
  description: string;
  /** Lua source loaded into the sandbox for this lesson. */
  code: string;
  /** What to run in the sandbox console after loading the lesson. */
  demo: LessonDemo;
  /** What the user should observe when the lesson works. */
  expected: string;
}

export const LESSONS: Lesson[] = [
  {
    id: "commands",
    title: "Commands",
    description:
      "Register a command with an optional typed argument. ctx.player is the sender and ctx.args holds the parsed values.",
    code: `register {
    "heal [<amount:int>]",
    run = function(ctx)
        local amount = ctx.args.amount or 4
        ctx.player:heal(amount)
        ctx.player:sendMessage("Healed " .. amount .. " HP")
    end,
}`,
    demo: { kind: "command", input: "/heal 6" },
    expected: "The console prints “Healed 6 HP” and the sandbox state shows the player at full health.",
  },
  {
    id: "events",
    title: "Events",
    description:
      "Listen for a server event and cancel it. e:cancel() stops the action and later handlers are skipped.",
    code: `mc.on("block.break", function(e)
    if e.block == "minecraft:diamond_ore" then
        e.player:sendMessage("Diamond ore is protected here.")
        e:cancel()
    end
end)`,
    demo: {
      kind: "event",
      name: "block.break",
      payload: { block: "minecraft:diamond_ore", pos: { x: 0, y: 64, z: 0 } },
    },
    expected: "The player message appears and the console reports that block.break was cancelled.",
  },
  {
    id: "reactivity",
    title: "Reactivity",
    description:
      "core:ref stores reactive state. Computed refs derive from it and effects rerun whenever a dependency changes.",
    code: `local ref = require "core:ref"

local damage = ref.new(0)
local doubled = ref.computed(function()
    return damage:get() * 2
end)

ref.effect(function()
    print("damage = " .. damage:get() .. ", doubled = " .. doubled:get())
end)

register {
    "dmg [<amount:int>]",
    run = function(ctx)
        damage:inc(ctx.args.amount or 1)
        ctx.player:sendMessage("Total damage: " .. damage:get())
    end,
}`,
    demo: { kind: "command", input: "/dmg 3" },
    expected: "The effect prints “damage = 3, doubled = 6” after the command.",
  },
  {
    id: "storage",
    title: "Storage",
    description:
      "player.data is a persistent table. Reloading the lesson keeps its values; only a full reset clears them.",
    code: `mc.on("player.join", function(e)
    local visits = (e.player.data.visits or 0) + 1
    e.player.data.visits = visits
    e.player:sendMessage("Visit #" .. visits)
end)`,
    demo: { kind: "event", name: "player.join" },
    expected:
      "Trigger player.join, reload the lesson, then trigger it again: the visit count continues instead of restarting.",
  },
  {
    id: "async",
    title: "Async",
    description:
      "async.task starts a background task and async.sleep pauses it without freezing the sandbox. One tick is 50 ms here.",
    code: `local async = require "async"

register {
    "countdown",
    run = function(ctx)
        ctx.player:sendMessage("Countdown started")
        async.task(function()
            for i = 3, 1, -1 do
                mc.broadcast(i .. "...")
                async.sleep(20)
            end
            mc.broadcast("Go!")
            ctx.player:heal(4)
        end)
    end,
}`,
    demo: { kind: "command", input: "/countdown" },
    expected: "3..., 2..., 1... and Go! appear one second apart while the console stays responsive.",
  },
  {
    id: "showcase",
    title: "Showcase",
    description:
      "A streak tracker combining reactive refs, a cancellable event, persistent player data and a delayed payout.",
    code: `local ref = require "core:ref"
local async = require "async"

local streak = ref.new(0)
local bonus = ref.computed(function()
    return 5 * streak:get()
end)
mc.on("block.break", function(e)
    if e.block == "minecraft:diamond_ore" then
        return e:cancel()
    end
    streak:inc(1)
    local mined = e.player.data.mined or 0
    e.player.data.mined = mined + 1
end)

register {
    "claim",
    run = function(ctx)
        local payout = bonus:get()
        local data = ctx.player.data
        data.coins = (data.coins or 0) + payout
        streak:set(0)
        async.task(function()
            async.sleep(20)
            local paid = "Paid " .. payout
            print(paid .. " coins; streak reset")
        end)
    end,
}`,
    demo: {
      kind: "event",
      name: "block.break",
      payload: { block: "minecraft:stone", pos: { x: 0, y: 64, z: 0 } },
    },
    expected:
      "Mining the block sets player.data.mined to 1; /claim adds 5 coins to player.data.coins and prints the payout one second later.",
  },
];
