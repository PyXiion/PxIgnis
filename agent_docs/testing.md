# Testing

Use the narrowest check that exercises the change: a unit test for pure logic, a Fabric smoke run for server
integration, or PxDev when the result depends on a client.

## Build

Run Gradle on JDK 25. Gradle uses a JDK 21 toolchain for the 1.21.11 target. Target properties live in
[`gradle/versions/`](../gradle/versions/), and `gradle.properties` defaults to 26.3.

```sh
./gradlew build -PtargetVersion=1.21.11
./gradlew build -PtargetVersion=26.3
```

The core jar is `build/libs/PxIgnis-<mod_version>-fabric-<target>.jar`.

## Development server

`./gradlew runServer -PtargetVersion=<target>` uses `run/` and loads the bundled voice and map canvas plugins
through the `devPlugins` configuration. Rebuild and restart to pick up plugin changes. Simple Voice Chat is
optional. To use another directory, pass `-PdevRunDir=<dir>` and put `eula.txt` there.

## Unit tests

Tests under `src/test/kotlin/ru/pyxiion/ignis/` use JUnit 5 via `kotlin-test-junit5`.

```sh
./gradlew test --tests '*DialogLuaTest' -PtargetVersion=26.3
```

`DialogLuaTest` exercises Lua routing and validation without a client. To check the Brigadier child map, reflect
`CommandNode.children`; `getChildren()` returns a collection. Do not call `MetaTableRegistry.init()` from pure tests:
it triggers Minecraft bootstrap.

## Lua examples

Run `bash tools/check-lua-examples.sh` with `luac5.2` and `lua-language-server` on PATH, or set `LUALS` to the
LuaLS executable. It parses the [package template](../template/lua-package/) and [PxDev panel fixture](../tools/pxdev-fixture/panel.lua)
with Lua 5.2, then checks them against [`lua-types/`](../lua-types/).

## Smoke suite

```
smoke/run.sh [all|<target>...]
```

Boots a real Fabric server per target with the production jar (`build/libs/PxIgnis-<v>-fabric-<t>.jar`, rebuilt only
when a source file is newer) and `smoke/ignis-smoke.lua`. It tests the same artifact users run, so mixins and the
remapped jar are exercised. Every check prints `[SMOKE] <name>: OK|FAIL <reason>`. A run passes when it reaches
`all done` with zero failures and zero unexpected `ERROR` or `FATAL` log lines. Find the log in
`build/smoke/<target>.log`.

- Isolation: each run uses a throwaway server dir in `$TMPDIR` (own world, own port, deleted on exit), so `run/` is
  untouched and targets cannot clash over a world.
- Downloads are shared in `PXIGNIS_SMOKE_CACHE` (default `${XDG_CACHE_HOME:-$HOME/.cache}/pxignis-smoke`).
  Gradle runs on JDK 25 when a jar rebuild is needed.
- Needs the EULA accepted: `eula=true` in `run/eula.txt` or `MINECRAFT_EULA=true`.
- `PXIGNIS_SMOKE_EXTRA="a.lua b.lua"` drops extra scripts next to the smoke script for one-off checks.
- `PXIGNIS_SMOKE_MODS="a.jar b.jar"` installs extra mod jars. `smoke/packages/` is copied into the test server's
  script root and exercises package entry points, dependency order, and local `require`.
- `PXIGNIS_SMOKE_MENU=true|false|flip` checks the generated pause-menu data pack. It does not render a dialog.
- Plugin wrappers: `plugins/voice/smoke/run.sh` runs with and without Simple Voice Chat;
  `plugins/mapcanvas/smoke/run.sh` checks map canvas server behavior.

## Client checks with PxDev

Use a temporary environment. Start an [integrated workshop](../docs/pxdev.md#open-a-single-player-workshop) for world
editing or a [dedicated server with clients](../docs/pxdev.md#run-multiplayer) for join and per-player behavior.
Use `--scripts DIR` to stage scripts. `pxdev status` shows the managed script root and logs.

For a join dialog, reconnect a managed client and check its screen with `client:observe()`. If the dialog has an
interactive callback, click once and assert the server-side effect. The [scenario runner](../docs/pxdev-workbench.md#confirm-effects-not-input-acknowledgements)
retries the assertion. See the [fixture scenarios](../tools/pxdev-fixture/scenarios/) for examples.
Keep artifacts with `--artifacts DIR` before closing the environment. For resource packs, use the activation check
in the [PxDev guide](../docs/pxdev.md#stage-a-client-resource-pack) and capture the resulting client view.
