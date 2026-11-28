# PxDev: Minecraft test environments

PxDev starts managed Minecraft servers and clients. Use the CLI to manage processes and worlds, then use the [Lua workbench](pxdev-workbench.md) to build, interact, and inspect.

## Open a single-player workshop

Run from a PxIgnis checkout on Linux with Python 3 and JDK 25. For a headless client, install `Xvfb`, `xauth`, and OpenGL support. PxDev uses a Loom development client and local offline identities; you don't need a launcher profile or Microsoft sign-in.

```sh
export PXDEV_ENV=$(./pxdev env create --temp)
trap './pxdev env close' EXIT
./pxdev client start builder --target 26.3 --headless
./pxdev client open builder workshop --create --flat
printf '%s\n' 'return mc.world("minecraft:overworld").name' | ./pxdev repl --home builder
# The JSON result contains "values":["overworld"].
```

The integrated server runs in `builder`. `--create` creates a normal world. `--flat` makes the vanilla flat preset the main overworld and requires `--create`.

To stage an existing save, pass `client open builder workshop --world /path/to/save`. To reopen the staged save, use `client open builder workshop`. Disconnect from the current world first.

## Run multiplayer

Build the dedicated server jar for the target you plan to run. Start the server and clients in one environment, using the same target. Pass `--eula` only if you accept the [Minecraft EULA](https://aka.ms/MinecraftEULA).

```sh
./gradlew assemble -PtargetVersion=26.3
export PXDEV_ENV=$(./pxdev env create --temp)
trap './pxdev env close' EXIT
./pxdev server start dev --target 26.3 --scripts ./tools/pxdev-fixture --eula
./pxdev client start alice --target 26.3 --headless
./pxdev client start bob --target 26.3 --headless
./pxdev client join alice dev
./pxdev client join bob dev
./pxdev status
```

The managed dedicated server binds to loopback. It runs in offline mode with spawn protection disabled; Alice and Bob join as normal players. `server start` accepts repeatable `--mod JAR` for additional mods and `--world DIR` for an existing save.

`client join NAME SERVER` joins a managed server by name. `client join NAME HOST:PORT` connects through Minecraft's normal multiplayer flow. An unmanaged connection gives the workbench no server authority. `client disconnect NAME` leaves the world without stopping the client.

## State and artifacts

Use `--env ID` before the command or set `PXDEV_ENV`. Names are local to that environment and can be reused in a separate one. `status [NAME]` reports state and the absolute `game_dir`, `world_dir`, `scripts_root`, and log paths.

`--scripts DIR` on `server start` or `client start` copies scripts into the managed root. Edit the reported `scripts_root` and run `./pxdev reload --home NAME` to apply changes there. Config, world, scripts, and storage belong to the environment; take any saves, exports, and logs you need out of it before `env close`.

Each `--headless` client gets its own virtual display and renders real frames. Startup requires a rendered frame. Omit `--headless` on a graphical workstation to see the client window.

`client stop NAME`, `server stop NAME`, and `env close` stop only processes owned by the environment. Environments isolate test state, not untrusted code running under the same OS user. Versioned downloads are shared across environments and the server shares its download cache with `smoke/run.sh`.

`logs NAME` reads the end of an instance's log; pass `--all` for the full log. Use the [workbench diagnostics](pxdev-workbench.md#diagnostics) for Lua failures during a scenario.
