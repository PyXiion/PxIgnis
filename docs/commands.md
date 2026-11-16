# Commands: `register { ... }`

Design contract for `register { ... }` and `handle:sub { ... }`. Script-facing behaviour (fields, syntax, argument types,
registration errors, reserved roots, cooldown, suggestions, `ctx`, permissions, examples) is stated once, in
`site/src/content/docs/reference/commands-api.md`; this file does not repeat it.

## Implementation map

- Fields, inheritance and validation: `CommandSpec.parse` (`CommandSpec.kt`).
- Syntax: `SyntaxParser` and `generateCommandPaths` (`CommandSyntax.kt`) expand a syntax into one path per
  optional-argument prefix and per `choice` option. `CommandSpec.paths` adds one path per alias.
- Argument types: `ArgumentTypes` maps each type name to a Brigadier type and to its `ctx.args` value.
  `CommandSyntax.kt` holds no Minecraft types.
- Tree: `CommandTrie` owns node visibility, the per-executor permission check and the conflict rules (see its KDoc).
- Load window and reserved names: `LuaCommandManager` (`open` until `registerAll()`, `RESERVED_COMMANDS`).
- Registration: `CommandRegistrar.install` for `register` and `handle:sub`; `CommandRegistrar.finish()` for generated help.
- Generated help: `finish()` adds one executor for each handle that has subcommands and no `run`; `canUse` decides
  which lines the sender sees.
- Execution: `CommandRegistrar.execute` runs the handler as a `LuaThread`. `CommandCooldowns.enter` is the gate and
  returns the refund used by `ctx:fail`.
- Failures: `ctx:fail` throws `CommandFailure`. `CommandRegistrar.report` handles it both for the executor and for
  `resumeAfterYield`, the resume path after an `async` yield. Other errors also go to `ScriptErrors`.
- Suggestions: `LuaSuggestions.provider` evaluates each source on every completion request. A function source runs on
  a `LuaThread` that cannot yield, under `ScriptWatchdog`.
