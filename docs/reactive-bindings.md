# Reactive bindings

Design notes for the binding model. The rules, the list of bindable fields and the examples are on the site:
[Binding to sidebars, holograms and more](https://ignis.pyxiion.ru/libraries/ref#binding-to-sidebars-holograms-and-more).
The template language is on [core:format](https://ignis.pyxiion.ru/libraries/format).

## Decisions

- `core:ref` is implemented in Kotlin and is the only reactive core. A binding is a Ref, a function wrapped in
  `ref.computed`, or a plain value that is set once.
- Plain string assignment unbinds (no error).
- `lines` accepts a per-slot table or a whole-table ref.
- Hologram and sidebar style props stay static (alignment, billboard, line width, and the rest). Text, boss bar
  fields and entity names are the bindable ones.
- Reactive text is `format.computed` in `core:format`. ui3d text uses the same template language, not printf.
- Format expression evaluation is reentrant: a computed can re-run inside another render.

## Lifetime (Kotlin core)

`core:ref` is implemented in Kotlin, the only reactive core. The Lua state is rebuilt on every script reload.

- Refs, effects and computeds hold Lua functions that die with their state. Each is registered in a per-state
  registry (owned by the runtime, not a global or `companion object`) that is cleared and disposed on reload.
- No effect, computed or watcher captures a `LuaState`. Every call into Lua takes the state from the provider at
  call time.
- Every binding (sidebar, hologram, boss bar, display, entity name, action bar) registers in the same registry, so
  reload, `destroy()` and owner disconnect all go through one disposal path.
