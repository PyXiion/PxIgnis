package ru.pyxiion.ignis

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import com.destroystokyo.paper.event.server.ServerTickEndEvent
import com.mojang.brigadier.tree.CommandNode
import io.papermc.paper.event.server.ServerResourcesReloadedEvent
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.server.permissions.PermissionSet
import org.bukkit.command.CommandSender
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.permissions.Permissions
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemCooldowns
import org.bukkit.craftbukkit.CraftServer
import org.bukkit.craftbukkit.CraftWorld
import org.bukkit.craftbukkit.entity.CraftEntity
import org.bukkit.craftbukkit.entity.CraftPlayer
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.server.ServerLoadEvent
import org.bukkit.plugin.java.JavaPlugin
import ru.pyxiion.ignis.commands.IgnisCommand
import ru.pyxiion.ignis.events.GameEvents
import ru.pyxiion.ignis.plugin.PluginManager
import ru.pyxiion.ignis.plugin.IgnisPlugin
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.sandbox.ModuleNames
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.jar.JarFile
import java.nio.file.Path
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.goal.GoalSelector
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate
import ru.pyxiion.ignis.api.RuntimeWorlds

// Experimental adapter. The shared runtime and Lua definitions are compiled unchanged.
class PaperIgnis : JavaPlugin(), Listener {
    private var hooks: PaperEventHooks? = null
    private val minecraft get() = (server as CraftServer).server

    override fun onEnable() {
        val eventHooks = PaperEventHooks()
        eventHooks.install()
        hooks = eventHooks
        PxIgnis.initialize(PaperPlatform(this, Path.of("").toAbsolutePath().normalize()))
        server.pluginManager.registerEvents(this, this)
    }

    override fun onDisable() {
        try {
            PxIgnis.stopping()
        } finally {
            RuntimeWorlds.stopped(minecraft)
            PxIgnis.stopped()
            hooks?.uninstall()
            hooks = null
        }
    }

    @EventHandler
    fun serverLoaded(event: ServerLoadEvent) {
        if (event.type != ServerLoadEvent.LoadType.STARTUP) return
        IgnisCommand.register(minecraft.commands.dispatcher)
        val types = java.nio.file.Files.createDirectories(dataFolder.toPath().resolve("bundled-types"))
        for (name in getResource("paper-lua-types.list")!!.bufferedReader().use { it.readLines() }) {
            getResource("lua-types/$name")!!.use {
                java.nio.file.Files.copy(it, types.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }
        PxIgnis.started(minecraft, types)
    }

    @EventHandler
    fun resourcesReloaded(event: ServerResourcesReloadedEvent) {
        if (PxIgnis.runtimeOrNull == null) return
        IgnisCommand.register(minecraft.commands.dispatcher)
        PxIgnis.reloaded()
    }

    @EventHandler
    fun tick(event: ServerTickEndEvent) {
        RuntimeWorlds.sweep(minecraft)
        PxIgnis.tick(minecraft)
    }

    @EventHandler
    fun join(event: PlayerJoinEvent) = PxIgnis.join((event.player as CraftPlayer).handle)

    @EventHandler
    fun leave(event: PlayerQuitEvent) = PxIgnis.leave(minecraft, (event.player as CraftPlayer).handle)

    @EventHandler
    fun entityLoad(event: EntityAddToWorldEvent) =
        PxIgnis.entityLoad((event.entity as CraftEntity).handle, (event.world as CraftWorld).handle)

    @EventHandler
    fun entityUnload(event: EntityRemoveFromWorldEvent) =
        PxIgnis.entityUnload((event.entity as CraftEntity).handle)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun breakBlock(event: BlockBreakEvent) {
        val player = (event.player as CraftPlayer).handle
        val block = event.block
        if (!GameEvents.breakBlock(player, net.minecraft.core.BlockPos(block.x, block.y, block.z),
                block.type.key.toString())) event.isCancelled = true
    }
}

private class PaperPlatform(private val owner: JavaPlugin, override val gameDir: Path) : IgnisPlatform {
    override val configDir get() = gameDir.resolve("config")
    override val isClient = false
    override fun checkPermission(source: SharedSuggestionProvider, name: String, fallback: Int): Boolean =
        checkPermission((source as? CommandSourceStack)?.bukkitSender, source.permissions(), name, fallback)

    override fun checkPermission(source: ServerPlayer, name: String, fallback: Int): Boolean =
        checkPermission(source.bukkitEntity, source.permissions(), name, fallback)

    private fun checkPermission(sender: CommandSender?, permissions: PermissionSet, name: String, fallback: Int): Boolean {
        if (sender != null && sender.isPermissionSet(name)) return sender.hasPermission(name)
        val level = when (fallback) {
            0 -> return true
            1 -> Permissions.COMMANDS_MODERATOR
            2 -> Permissions.COMMANDS_GAMEMASTER
            3 -> Permissions.COMMANDS_ADMIN
            4 -> Permissions.COMMANDS_OWNER
            else -> return false
        }
        return permissions.hasPermission(level)
    }

    override fun tracking(entity: Entity): Collection<ServerPlayer> =
        entity.bukkitEntity.trackedBy.map { (it as CraftPlayer).handle }

    private fun field(type: Class<*>, name: String) =
        type.getDeclaredField(name).apply { check(trySetAccessible()) }

    private val children = field(CommandNode::class.java, "children")
    private val literals = field(CommandNode::class.java, "literals")
    private val cooldownEntries = field(ItemCooldowns::class.java, "cooldowns")
    private val cooldownTick = field(ItemCooldowns::class.java, "tickCount")
    private val cooldownEnd = field(Class.forName(ItemCooldowns::class.java.name + "\$CooldownInstance"), "endTime")

    @Suppress("UNCHECKED_CAST")
    override fun commandChildren(node: CommandNode<*>) = children.get(node) as MutableMap<String, CommandNode<*>>
    @Suppress("UNCHECKED_CAST")
    override fun commandLiterals(node: CommandNode<*>) = literals.get(node) as MutableMap<String, CommandNode<*>>

    override fun cooldownRemaining(cooldowns: ItemCooldowns, group: Identifier): Int {
        val entry = (cooldownEntries.get(cooldowns) as Map<*, *>)[group] ?: return 0
        return maxOf(0, cooldownEnd.getInt(entry) - cooldownTick.getInt(cooldowns))
    }

    @Suppress("UNCHECKED_CAST")
    override val displayInterpolationStart =
        field(Display::class.java, "DATA_TRANSFORMATION_INTERPOLATION_START_DELTA_TICKS_ID")
            .get(null) as EntityDataAccessor<Int>

    private fun setter(type: Class<*>, name: String) =
        type.getDeclaredMethod(name, Int::class.javaPrimitiveType).apply { check(trySetAccessible()) }
    private val teleportSetter = setter(Display::class.java, "setPosRotInterpolationDuration")
    private val backgroundSetter = setter(Display.TextDisplay::class.java, "setBackgroundColor")
    private val lineWidthSetter = setter(Display.TextDisplay::class.java, "setLineWidth")
    override fun setDisplayTeleport(display: Display, ticks: Int) { teleportSetter.invoke(display, ticks) }
    override fun setDisplayBackground(display: Display.TextDisplay, color: Int) { backgroundSetter.invoke(display, color) }
    override fun setDisplayLineWidth(display: Display.TextDisplay, width: Int) { lineWidthSetter.invoke(display, width) }

    private val goalSelectorField = field(Mob::class.java, "goalSelector")
    private val goalInit = Mob::class.java.getDeclaredMethod("registerGoals").apply { check(trySetAccessible()) }
    override fun goalSelector(mob: Mob) = goalSelectorField.get(mob) as GoalSelector
    override fun targetSelector(mob: Mob) = mob.targetSelector
    override fun restoreGoals(mob: Mob) { goalInit.invoke(mob) }
    override fun structureEntities(template: StructureTemplate) = template.entityInfoList
    override fun createWorld(server: MinecraftServer, id: Identifier): Pair<ServerLevel, () -> Unit> =
        PaperWorldBackend.create(server, id)
    override fun discoverPlugins(): List<PluginManager.Loaded> {
        val out = mutableListOf<PluginManager.Loaded>()
        for (registration in owner.server.servicesManager.getRegistrations(IgnisPlugin::class.java)) {
            val provider = registration.provider
            val plugin = registration.plugin
            val from = "plugin from Paper plugin '${plugin.name}'"
            try {
                val id = provider.id
                when {
                    !ModuleNames.isValidId(id) -> ScriptErrors.error(from, "invalid plugin id '$id': ids are [a-z0-9_-]+")
                    out.any { it.plugin.id == id } -> ScriptErrors.error(from, "duplicate plugin id '$id'")
                    else -> {
                        val types = runCatching { extractTypeStubs(provider, id) }
                            .onFailure { PxIgnis.logger.warn("Could not unpack Lua types for {}", id, it) }.getOrNull()
                        out += PluginManager.Loaded(provider, plugin.pluginMeta.version, types)
                    }
                }
            } catch (e: Exception) {
                ScriptErrors.error(from, e)
            }
        }
        return out
    }

    private fun extractTypeStubs(provider: IgnisPlugin, id: String): Path? {
        val code = provider.javaClass.protectionDomain.codeSource?.location ?: return null
        if (code.protocol != "file") return null
        val path = Path.of(code.toURI())
        if (!Files.isRegularFile(path)) return null
        return JarFile(path.toFile()).use { jar ->
            val entries = jar.entries().asSequence().filter { entry ->
                !entry.isDirectory && entry.name.startsWith("lua-types/") &&
                    entry.name.removePrefix("lua-types/").matches(Regex("[A-Za-z0-9._-]+\\.lua"))
            }.toList()
            if (entries.isEmpty()) return@use null
            val dir = Files.createDirectories(owner.dataFolder.toPath().resolve("extension-types").resolve(id))
            Files.list(dir).use { files ->
                files.filter { it.fileName.toString().endsWith(".lua") }.forEach(Files::delete)
            }
            for (entry in entries) {
                val file = dir.resolve(entry.name.removePrefix("lua-types/"))
                jar.getInputStream(entry).use { Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING) }
            }
            dir
        }
    }
}
