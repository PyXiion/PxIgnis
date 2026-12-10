# Lua environment

- **Runtime**: PxLuaNova (Lua 5.2), composite build from `pxluanova/`.
- **Script roots**: `script_roots` in `config/pxignis.json`, default `["config/ignis"]`. Relative entries resolve
  against the server run dir, absolute ones are allowed. Roots load in order, with top-level `.lua` files sorted
  alphabetically inside each root. The first root wins for duplicate filenames. Missing roots are skipped with a
  warning; if no root has a script, the loader copies the bundled `demo.lua` into the first root.
  See [Configuration](../site/src/content/docs/reference/configuration.md).
- **Preload scripts**: `*.preload.lua` at any depth of a root (`ScriptRoots.preloadFiles`); skipped by `ScriptLoader`
  and `ScriptWatcher`. `preload/Preload.kt` runs them lazily when the first server `PackRepository` is built
  (`PackRepositoryMixin` → `PreloadPack.newSource()`), one fresh state per file: stdlib + `require` + strict globals +
  the `preload` table (`preload.dimension` only, see `DimensionSpec.kt`); no `mc`. A failing file is reported via
  `ScriptErrors` and contributes nothing. Declarations keep their `Source(root, file)`; `PreloadPack` writes one data
  pack per source into `config/pxignis/preload-packs` (dimension + dimension_type JSON; `Compat.HAS_WORLD_CLOCKS`
  selects the 26.x type fields). `IgnisRuntime.reload` only calls `Preload.warnIfChanged()`. Types:
  [`lua-types/20-preload.lua`](../lua-types/20-preload.lua); [Preload](../site/src/content/docs/reference/preload.md).
- **`package.path`**: `<root>/?.lua;<root>/?/init.lua` for every root in order; the trailing `?.lua` (working dir) is
  not exposed. `require` searches the same roots in the same order, so the first root wins for a duplicate module and a
  module must stay inside the root it was resolved from (symlinks included).
- **Loaded libs**: `math`, `string`, `table`, `bit32`, `package` (custom), `coroutine`. **Not loaded**: `io`,
  `os`, `debug`.
- **Gameplay globals**: `mc`, `vec(x,y,z)`, `particle(id, data?)`, `register { syntax, run, ... }`.
- **Built-ins**: [`core:*` libraries](../site/src/content/docs/libraries/overview.md) ship with the mod.
  `installStdlib` in `ScriptEnvironment.kt` installs `core:ref` in `package.loaded`. The library owns effects,
  computed refs, and bindings for that state. Environment rebuild and shutdown dispose them. `require "async"` provides
  [tasks and workers](../site/src/content/docs/reference/async-api.md).
  `core:ui3d` builds on `core:display` and `core:ref`; see the [UI3D design](../docs/ui3d.md).
- **`require` names** (`sandbox/ModuleNames.kt` parses, `sandbox/LuaPackage.kt` loads): a closed namespace set
  `core:`, `pkg:`, `ext:`; any other `x:` is an error (no `ns:a.b` folder fallback). `pkg:id` is a package's entry,
  `pkg:id.a.b` a file inside it, `ext:id[.sub]` a plugin module, a plain `a.b` is `<root>/a/b.lua` (or
  `a/b/init.lua`). Cache keys in `package.loaded` are canonical names. A require cycle fails with the chain.
- **Script packages** (`packages/`): `config/ignis/packages/<folder>/ignis.json` (`id`, `version`, `entry`,
  `depends`, `optional`; ranges are Fabric `VersionPredicate`s, `ext:` ranges are checked against the plugin mod's
  version). `PackageManifest` parses, `PackagePlan` (pure) decides order (Kahn, id tiebreak over `depends` +
  `optional`), failures, cascade (`depends` dependents) and cycles; `PackageDiscovery` scans every script root's
  `packages/`; `PackageLoader` runs them eagerly in `IgnisRuntime.reload` after `ScriptEnvironment.rebuild` and
  before the loose scripts. Package code runs in its own environment table (`__index`/`__newindex` = `_G`) whose
  `require` resolves plain names inside the package folder only (the env is a `PackageEnv`, which
  `async.parallel`'s `Snapshotter`/`ProtoScan` treat as the globals). A failing entry is reported by `LuaPackage` through `ScriptErrors` and skips
  its dependents. A manifest edit is picked up by `ScriptWatcher`.
- **Plugins** (`plugin/IgnisPlugin.kt`, design `docs/plugins.md`): Fabric entrypoint key `pxignis`. `PluginManager`
  discovers them at server start. `onEnvironment` runs after `mc` is set, before package entries and loose scripts.
  Wrapper extensions are per environment. `env.onClose` runs after `uninit` on reload and also at shutdown.
  Plugin module tables are copied per calling package, with plain functions wrapped to give `env.file(path)` the
  caller's context. Continuable functions and objects with a metatable are passed through.
  Authoring a plugin: implement `IgnisPlugin`, register `"pxignis": [{"adapter": "kotlin", "value": "..."}]`, depend on
  `pxignis`, release resources in `env.onClose`, and ship Lua stubs in `lua-types/*.lua`. `EditorSupport` copies those
  stubs to `config/ignis/.types/plugins/<id>/`. Do not retain Lua values across environments.
  [`ext:pxdev`](../docs/pxdev-workbench.md) is supplied by an enabled workbench.
- **Scheduler**: ticked via `ServerTickEvents.END_SERVER_TICK`. Tasks cleared on reload and server stop.
- **Reload and storage**: a compile error in a loose script rejects an in-place reload and keeps the active state.
  Package or script execution errors are reported in the applied reload. `uninit` runs before teardown, and `init`
  after loading packages and scripts. `mc.data` and `player.data` persist across reload; wrappers and handlers
  belong to the runtime lifecycle. See [Storage](../site/src/content/docs/reference/storage.md).
- **Parallel workers** (`async.parallel`, package `ru.pyxiion.ignis.parallel`): one `LuaState` per pool thread.
  `installStdlib` builds the shared standard environment on that thread. The gameplay globals `mc`, `particle`,
  and `register` are main-only. Values cross as `Snap`s (`Snapshotter` → `Materializer`); stdlib
  tables/functions cross as paths (`StdlibRegistry`). Invariant: only `table.freeze` (and the `vec` metatable) may call
  `LuaTable.freeze()`; a frozen table has no metatable and holds only primitives and frozen tables, which is what
  makes passing it by reference safe. Shared state lives only in `SharedObject`s. The string metatable
  is per `LuaState` (`LuaState.stringMetatable`).

## Globals

Assigning a global is allowed (`function handler() ... end` at top level defines one). Reading a global that was never
assigned is an error (`global 'x' is not defined`); probe an optional global with `rawget(_G, "x")`. The guard is a
`__index` on the main state's `_G` installed last in `ScriptEnvironment.rebuild` (`installStrictGlobals`); workers
install their own.
