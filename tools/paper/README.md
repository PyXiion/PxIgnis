# Paper 26.3 experiment

Lua modules and event names are shared with Fabric, but coverage is not yet identical. This is not a release artifact.
The development build targets Paper 26.3 build 273. Its Java agent instruments Minecraft server classes.

## Local build

Use Java 25, Python 3, Bash and Linux command-line utilities. Start the pinned Paper server once (or run Paperclip in patch-only mode) so that its run directory contains `versions/` and `libraries/`. Build the two jars for PxLuaNova from this checkout's `pxluanova` included build. Supply the BCEL 6.8.2 and Fabric Loader jars listed in the build dependencies. Only the Fabric Loader version-predicate implementation is bundled (no Fabric bootstrap).

```sh
JAVA_HOME=/path/to/jdk25 tools/paper/build.sh \
  /path/to/paper-run /path/to/gradle-9.8.2/lib \
  /path/to/pxluanova-core-3.1.0.jar /path/to/pxluanova-jse-3.1.0.jar \
  /path/to/bcel-6.8.2.jar /path/to/fabric-loader.jar
```

Copy `PxIgnis-paper-dev.jar` into `plugins/` and keep `ignis-paper-hook.jar` in the run directory.
Start with `java -javaagent:ignis-paper-hook.jar -jar paper.jar nogui`.

## Java extensions

Include PxIgnis as a dependency in your Paper plugin metadata. During your plugin's `onEnable`,
register an existing `IgnisPlugin` implementation with the Paper services registry:

```kotlin
server.servicesManager.register(IgnisPlugin::class.java, MyExtension(), this, ServicePriority.Normal)
```

As on Fabric, the extension registers its module during `onEnvironment` and Lua uses `require("ext:my_extension")`.
Use the plugin's metadata version for package dependency constraints. Optional LuaLS stubs come from
the extension jar's `lua-types/` directory. Register before server startup completes; adding/removing a
Java plugin at runtime is not the same as reloading scripts. Fabric-only extension binaries are not Paper plugins.

## Open in an IDE

| Target | Gradle root / import location | JDK |
| --- | --- | --- |
| Fabric | Repository root (`settings.gradle`) | 25 for Gradle; compile target selected by `targetVersion` |
| Paper 26.3 | `paper/` (`paper/settings.gradle`) | 25 |
| Paper Java agent | `:hook` under the Paper Gradle root | 25 |

For IntelliJ, open the appropriate directory **as a Gradle project**. Do not add NMS JARs as manual IDE libraries. Keep the Fabric and Paper imports in separate projects (or open two Git worktrees if you need both indexed in separate windows at the same time): they deliberately compile the same Kotlin runtime against different Minecraft classpaths. Do not attach the two roots to the same IntelliJ project. On Paper, Gradle supplies NMS through the pinned Paperweight dev bundle and opens PxLuaNova as an included source build. On Fabric, changing `targetVersion` requires a Gradle reload; Loom's `genSources` is available for navigation into Minecraft.

On a clean Paper checkout, prepare the NMS model once from the repository root:
`./gradlew -p paper paperweightUserdevSetup`. Reload the Gradle project if you already opened IntelliJ.
A raw Gradle model can list the generated NMS JAR before that file exists; don't point the IDE to another server version to compensate.
On Windows use `gradlew.bat` for the same commands.

From the repository root the online development build is `./gradlew -p paper assemble`. Its deployable outputs are `paper/build/libs/pxignis-paper-*-paper-dev.jar` and `paper/hook/build/libs/ignis-paper-hook.jar`; the `slim` and `sources` jars are not deployment artifacts. The manual build above is still an offline fallback, not the IDE project.

For Lua, open the repository root (or the live server's `config/ignis/`) using an editor with **LuaLS**. The repo configuration uses `lua-types/`; a new server workspace uses the installed `.types/` directory. LuaLS may ask once whether to trust the included `pxignis-luals.lua` resolver. It only resolves module names to stubs; it does not run the game or game scripts. Built-in imports such as `require("core:display")` get real member types. Existing server `.luarc.json` files remain untouched: to enable this there, add these two keys without removing your other settings:

```json
"runtime.plugin": ".types/pxignis-luals.lua",
"runtime.pluginArgs": [".types"]
```

Compiled Java extension APIs are typed when they ship matching stubs. For custom extensions in an installed workspace, naming the primary stub `<extension-id>.lua` lets the resolver find it under `.types/plugins/<extension-id>/`. Dynamic module exports are not inferred from server execution.
