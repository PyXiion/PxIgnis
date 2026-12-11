# PxDev Lua workbench

Run Lua against a managed Minecraft world. The workbench uses the world's PxIgnis runtime and returns values, images, and diagnostics to the caller.

## Run a scenario

Follow the [multiplayer setup](pxdev.md#run-multiplayer), then save this scenario as `views.lua`:

```lua
local dev = require "ext:pxdev"
local alice = assert(dev.clients.alice)
local bob = assert(dev.clients.bob)
local player = assert(alice:player(), "Alice is not on the home server")

alice:look { yaw = 90, pitch = 0 }
local a, b = alice:observe(), bob:observe()
return { name = player.name, alice = a.image, bob = b.image }
```

```sh
./pxdev run --home dev --artifacts ./views views.lua
# The JSON result contains the player name and paths to both PNGs.
```

One workbench has one home: a managed dedicated server or the integrated server for an open single-player world. `mc`, `vec`, `World`, `Player`, events, and modules come from that runtime. Use `--home builder` after opening the [single-player workshop](pxdev.md#open-a-single-player-workshop).

`run` executes a named Lua file with fresh bindings against a prepared environment. `require` uses the home's script roots. A chunk can yield for client input, screenshots, or `async` operations. Await anything your assertion depends on. A normal return exits zero; an uncaught error, cancellation, deadline, or unavailable home exits nonzero. Source errors include the Lua filename and line when available.

## Explore with `repl`

```sh
printf '%s\n' 'room = vec(0, 64, 0)' | ./pxdev repl --home builder
printf '%s\n' 'return room.x, room.y, room.z' | ./pxdev repl --home builder
# The second result contains "values":[0,64,0].
```

Each line is a Lua chunk. End a line with `\` to continue it. Use `return` to inspect values, `print` to write to the submission's `output`, and `:quit` to leave.

REPL globals persist across submissions and CLI disconnects without assigning to project globals by default. This is a namespace, not a security boundary. Use `repl --workspace NAME` to give a person or agent its own persistent globals; the default workspace is `repl`. Use `:token` and `repl --if-generation TOKEN` to require the same runtime generation on reconnect (`--session TOKEN` is an alias). A piped REPL reports each reply and exits nonzero if any submitted chunk failed; an interactive REPL continues after a chunk error. An applied reload, integrated-world close, or home shutdown invalidates old bindings and pending requests. A rejected reload preserves them. Cancellation does not roll back actions that have already reached Minecraft.

## Edit and export a structure

Start `builder` with `--scripts DIR` containing `rooms/gate.nbt` and open the workshop. Save this to `gate.lua` and run `./pxdev run --home builder gate.lua`:

```lua
local dev = require "ext:pxdev"
local builder = assert(dev.clients.builder)
local player = assert(builder:player())
local world = player.world
local p = player.pos
local x, y, z = math.floor(p.x), math.floor(p.y), math.floor(p.z) + 4
local at = vec(x, y, z)
local gate = mc.loadStructureFile("rooms/gate.nbt")
assert(gate:place(world, at))
world:setBlock(at, "minecraft:polished_andesite")

local size = gate.size
local corner = vec(x + size.x - 1, y + size.y - 1, z + size.z - 1)
world:captureStructure(at, corner, { entities = false }):save("rooms/gate-preview.nbt")
return builder:camera():render { at = vec(x + 3, y + 4, z - 5), look_at = at }.image
```

Copy `rooms/gate-preview.nbt` from the `scripts_root` shown by `./pxdev status builder` before closing the environment. Structure import, placement, editing, and capture use the [PxIgnis structure API](../site/src/content/docs/reference/structure-api.md).

## Inspect and control clients

| Method | Result or input |
| --- | --- |
| `dev.capabilities()` | Home and discovered client and server names |
| `client:capabilities()` | Current controls and observation support |
| `client:status()` | Connection, screen, and player identity |
| `client:player()` | Native `Player` on the home authority, or `nil` |
| `client:observe()` | Frame, pose, crosshair, screen, and GUI data |
| `client:camera():render { at, look_at }` | Frame from a loaded viewpoint |
| `client:look { yaw, pitch }` | Absolute angles in degrees |
| `client:move(direction, ticks)` | Hold `forward`, `back`, `left`, or `right` for client ticks |
| `client:use()`, `client:attack()` | One player input |
| `client:click(view, x, y[, button])` | Click in image pixels from the top-left |
| `client:scroll(steps[, view, x, y])` | Positive steps scroll up; a GUI requires coordinates |
| `client:key(view, key)`, `client:text(view, text)` | Input to the observed screen |
| `client:command(text)` | Player command without a leading `/` |
| `client:messages([after])` | Chat, system messages, and a connection-scoped cursor |

A camera render does not move the player or change the aim of their input. Player input uses normal permissions. A completed action does not establish that the server applied it or that a client has rendered its result.

Use an observation from the same client for GUI input. A change of connection, world, player, screen, or viewport invalidates that observation. Contents can still change on the same screen.

### Address a second authority

`dev.servers.qa:call("dev.probes", "check_room", room_id)` calls an exported Lua function on `qa`. That function uses `qa`'s native `mc`. Pass strings, numbers, booleans, nils, contiguous arrays, and string-keyed tables. Return those values or image artifacts. Lua wrappers, refs, functions, and source strings are not a remote execution interface. A failed call is not retried automatically.

## Read results and images

`run` and non-interactive `repl` emit one JSON object per submission. `values` holds the Lua return values; an image is an `{"$image": n}` reference into the 1-based `images` array. Each entry has `path`, `mime`, `bytes`, and `sha256`.

`--artifacts DIR` keeps PNGs at a path you choose. The default is the environment's artifact directory, which `env close` removes. A tool frontend can attach the files as images in the same call that returns the structured result. For example, from an OMP Python `eval` tool:

```python
import json, subprocess
from PIL import Image

result = subprocess.run(
    ["./pxdev", "run", "--home", "dev", "views.lua"], capture_output=True, text=True
)
if result.stdout:
    reply = json.loads(result.stdout)
    print(reply)
    for item in reply.get("images", []):
        with Image.open(item["path"]) as image:
            print(image)
else:
    print(result.stderr)
```

## Diagnostics

Each execution includes Ignis diagnostics with an instance, severity, context, and sequence. An event handler's error is a diagnostic; it does not fail an otherwise successful chunk. An uncaught error in the chunk appears in `error` alongside any captured output.

Use `:diagnostics` in the REPL to read the retained stream. It reports a gap if events expired before the last cursor. `pxdev logs NAME` reads the underlying process log.

## Confirm effects, not input acknowledgements

`scenario` runs named steps in a JSON manifest. Each step has an optional `input` Lua file submitted **once**, then a required `check` Lua file submitted until it returns `true` or reaches the deadline. Checks start fresh each time and should be read-only/idempotent. Return a Boolean followed by optional serializable evidence, e.g. `return observed == expected, {score = observed}`. Named files resolve relative to the manifest. Set `timeout_ms` (default 5000; begins before input), `poll_ms` (default 100), and `client` for a best-effort failure screenshot. A lost reply does not roll back gameplay and input is never automatically retried. The runner pins the home generation before submitting input. A reload or restart aborts with JSON status `generation_changed` and expected/observed tokens; no check can pass using a new generation. The optional failure frame is observational and may depict the replacement generation (its receipt retains the token).

Start the dedicated home with `--scripts tools/pxdev-fixture`, start and join a client named `alice`, then run:

```sh
./pxdev scenario --home dev --artifacts ./proof tools/pxdev-fixture/scenarios/button.json
./pxdev scenario --home dev --artifacts ./proof tools/pxdev-fixture/scenarios/button-timeout.json
```

These fixtures set up a real UI3D button. The first verifies the server's score after a client use input. The second deliberately aims away after the first press and expects a score of 2, so the final step must time out without a second score. Use a fresh disposable environment, not a production server. Screenshot collection is best effort and has its own five-second timeout; it does not turn a failure into success.

The command emits one JSON receipt. Completed steps include elapsed milliseconds, attempts, input and last check (including their diagnostics/cursors). A failing step stops the run with exit 1 and includes bounded home/client log tails and a failure image reference when available. The image paths are under a per-run subdirectory of `--artifacts`.
