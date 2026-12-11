# Run and inspect Minecraft with PxDev

Find a PxIgnis checkout that contains the executable `pxdev` and matches the API version you want to test. Run the shell commands below from that checkout, even when the scripts and the skill live in other directories. On Linux, use Python 3 and JDK 25. Headless rendering also needs Xvfb, xauth and OpenGL.

```sh
# Run in a disposable shell. Closing it stops this environment.
PXDEV_ENV=$(./pxdev env create --temp) || exit
export PXDEV_ENV
trap './pxdev env close' EXIT
./pxdev client start builder --target 26.3 --headless
./pxdev client open builder workshop --create --flat
printf '%s\n' 'return assert(mc.world("minecraft:overworld")).name' | ./pxdev repl --home builder
# The reply contains "values":["overworld"].
```

## Choose a world and home

The integrated workshop runs the Loom development classpath. It is convenient for inspecting assets or iterating on one world. Use `--world /path/to/save` on `client open` to stage an existing save, and disconnect before switching worlds.

For multiplayer or a production JAR, build the dedicated server and start its clients in the same environment. Run this in a fresh shell. Pass `--eula` only if you have accepted the Minecraft EULA.

```sh
./gradlew assemble -PtargetVersion=26.3
PXDEV_ENV=$(./pxdev env create --temp) || exit
export PXDEV_ENV
trap './pxdev env close' EXIT
./pxdev server start dev --target 26.3 --eula
./pxdev client start alice --target 26.3 --headless
./pxdev client join alice dev
./pxdev status
# The environment lists a dedicated home dev and a connected client alice.
```

Use the same target version for all instances. Dedicated startup selects the JAR from `build/libs/` by checkout version and target. Add another client with its own name for per-player tests. Keep the environment ID if another shell will run commands against it. Pass `--env ID` before the subcommand or export `PXDEV_ENV` there.

## Playtest with a user

When the user wants to try changes live, start a dedicated home as above and let them join with their regular Minecraft client on the same target version. Read `game_port` from `./pxdev status dev` and send them `127.0.0.1:PORT` if they are on the same machine. The player's own client joins independently of any managed clients you start.

For a user on another machine with SSH access to the host, forward the loopback port. For example, if `game_port` is `41235`, the user runs this on their machine and joins `127.0.0.1:25565` while the tunnel is open.

```sh
ssh -N -L 127.0.0.1:25565:127.0.0.1:41235 USER@HOST
```

Keep the environment and the shell that owns its cleanup open for the playtest. Edit the staged scripts and apply Lua changes with `./pxdev reload --home dev`. Ask the user to repeat the affected action after the reload and use `./pxdev run --home dev` or `repl --home dev` to inspect server state. The user's regular client does not appear in `ext:pxdev.clients`. Ask for their own capture when you need to see their exact viewpoint.

## Iterate on scripts

Pass `--scripts /path/to/scripts` when starting the process that hosts the world. PxDev stages a copy. Use `./pxdev status NAME` to find its `scripts_root`, `game_dir`, `world_dir` and logs. Edit the staged copy and use `./pxdev reload --home NAME` to apply changes. Restart for preload or launch-time changes.

Use `./pxdev run --home NAME /path/to/check.lua` for fresh Lua bindings and `./pxdev repl --home NAME --workspace NAME` for persistent exploratory bindings. The home is `builder` for the examples with an integrated server and `dev` for the dedicated server. An applied reload invalidates workbench bindings and pending work.

Inspect the JSON `diagnostics` even when a command succeeds. Use REPL `:diagnostics` and `./pxdev logs NAME --lines 80` to diagnose script errors, failed connections, or a client waiting on a screen.

## Drive and capture the client

Save this as `view.lua` outside the staged script root and run it against the integrated workshop.

```lua
local client = assert(require("ext:pxdev").clients.builder)
local view = client:observe()
return { image = view.image, screen = view.screen and view.screen.title }  -- captures the player's view
```

```sh
./pxdev run --home builder --artifacts /path/to/proof /path/to/view.lua
# Open the PNG listed under images[].path.
```

| Need | Use |
|---|---|
| Check connection and controls | `client:status()` and `client:capabilities()` |
| Get the server-side player | `client:player()` when the client belongs to the home |
| Aim and move | `client:look { yaw, pitch }` in degrees and `client:move("forward", ticks)` |
| Interact with the world | `client:use()`, `client:attack()`, or `client:scroll(steps)` |
| Use a screen | `client:observe()` then `client:click(view, x, y)`, `client:key(view, key)` or `client:text(view, text)` |
| Inspect a model from another angle | `client:camera():render { at, look_at }` at a loaded location, with the screen closed |

Screen inputs use framebuffer pixels measured from the top left. Refresh the observation when the connection, world, player, screen, viewport or layout changes. Free-camera capture leaves the player's aim unchanged. Use the player view to choose an input target.

Return the image object from Lua. In the JSON reply, a `$image` value indexes the `images` array starting at 1. Store PNGs and reports outside the temporary environment if they must survive cleanup.

## Verify one input with a scenario

Use a JSON manifest with an `input` chunk and a separate read-only `check` chunk for each step. PxDev submits the input once and retries the check until it returns `true` or the deadline expires. The check starts with fresh bindings on each attempt. Return a Boolean first and evidence second.

For a flat workshop with a clear path in front of `builder`, put these three files in the same directory.

`walk.json`

```json
{
  "steps": [
    {"name": "walk forward", "client": "builder", "input": "move.lua", "check": "moved.lua"}
  ]
}
```

`move.lua`

```lua
local client = assert(require("ext:pxdev").clients.builder)
local pos = assert(client:player()).pos
mc.data.pxdev_walk_start = { x = pos.x, z = pos.z }
client:move("forward", 8)  -- holds forward for eight client ticks
```

`moved.lua`

```lua
local client = assert(require("ext:pxdev").clients.builder)
local pos = assert(client:player()).pos
local start = assert(mc.data.pxdev_walk_start)
local dx, dz = pos.x - start.x, pos.z - start.z
local distance = math.sqrt(dx * dx + dz * dz)
return distance > 0.1, { distance = distance }  -- passes when the server sees horizontal movement
```

```sh
./pxdev scenario --home builder --artifacts /path/to/proof /path/to/walk.json
# A passing step includes the measured distance in last_check.values.
```

Set `timeout_ms` or `poll_ms` when the default 5000 ms deadline or 100 ms poll interval does not fit the action. A reload or restart aborts the scenario with `generation_changed`. If a step fails, inspect the last check, logs and the best-effort failure frame from the named client. An input whose reply was lost may already have taken effect.

## Stage a resource pack

Pass `--resource-pack /path/to/pack.zip` to `client start`. Compare the receipt's `resource_pack.sha256` with the source ZIP and check that `resource_pack.verification` is `active_client_resource_manager`. Capture your model from the player's view after joining to check the rendered asset.

## Record motion or sound

Use the checkout's `tools/pxdev-record.py` on Linux X11. Take the display and Xauthority file from `./pxdev status NAME` and set the region to the client window in pixels. Start recording before the action.

```sh
XAUTHORITY=/path/to/client.xauth python3 tools/pxdev-record.py \
  --display :99 --region 1280x720+0,0 --seconds 12 --output /path/to/action.mp4
# The final receipt describes the recorded MP4 and its streams.
```

For audio, supply a PulseAudio or PipeWire-Pulse monitor with `--audio-source` and use `--require-audio-signal` if the preflight should reject a silent source. Listen to the actual recording for the cue.
