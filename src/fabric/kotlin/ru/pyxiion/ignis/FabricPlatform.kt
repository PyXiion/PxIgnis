package ru.pyxiion.ignis

import net.fabricmc.api.EnvType
import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.Mob
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate
import ru.pyxiion.ignis.mixins.MobEntityMixin
import ru.pyxiion.ignis.mixins.StructureTemplateMixin
import ru.pyxiion.luanova.vm2.LuaError
import com.mojang.brigadier.tree.CommandNode
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Display
import net.minecraft.world.item.ItemCooldowns
import ru.pyxiion.ignis.mixins.CommandNodeMixin
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import me.lucko.fabric.api.permissions.v0.Permissions
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.world.entity.Entity
import net.minecraft.server.level.ServerPlayer
import ru.pyxiion.ignis.plugin.IgnisPlugin
import ru.pyxiion.ignis.plugin.PluginManager.Loaded
import ru.pyxiion.ignis.sandbox.ModuleNames
import ru.pyxiion.ignis.runtime.ScriptErrors

internal object FabricPlatform : IgnisPlatform {
    private val loader get() = FabricLoader.getInstance()
    override val configDir get() = loader.configDir
    override val gameDir get() = loader.gameDir
    override val isClient get() = loader.environmentType == EnvType.CLIENT
    override fun checkPermission(source: SharedSuggestionProvider, name: String, fallback: Int) =
        Permissions.check(source, name, fallback)
    override fun checkPermission(source: ServerPlayer, name: String, fallback: Int) =
        Permissions.check(source, name, fallback)
    override fun tracking(entity: Entity) = PlayerLookup.tracking(entity)
    override fun commandChildren(node: CommandNode<*>) = (node as CommandNodeMixin).children
    override fun commandLiterals(node: CommandNode<*>) = (node as CommandNodeMixin).literals
    override fun cooldownRemaining(cooldowns: ItemCooldowns, group: Identifier): Int {
        val entry = cooldowns.cooldowns[group] ?: return 0
        return maxOf(0, entry.endTime() - cooldowns.tickCount)
    }
    override val displayInterpolationStart get() = Display.DATA_TRANSFORMATION_INTERPOLATION_START_DELTA_TICKS_ID
    override fun setDisplayTeleport(display: Display, ticks: Int) { display.posRotInterpolationDuration = ticks }
    override fun setDisplayBackground(display: Display.TextDisplay, color: Int) { display.backgroundColor = color }
    override fun setDisplayLineWidth(display: Display.TextDisplay, width: Int) { display.lineWidth = width }
    override fun goalSelector(mob: Mob) = (mob as MobEntityMixin).goalSelector
    override fun targetSelector(mob: Mob) = (mob as MobEntityMixin).targetSelector
    override fun restoreGoals(mob: Mob) { (mob as MobEntityMixin).invokeInitGoals() }
    override fun structureEntities(template: StructureTemplate) =
        (template as? StructureTemplateMixin)?.entities
            ?: throw LuaError("Не удалось получить доступ к сущностям структуры")
    override fun createWorld(server: MinecraftServer, id: Identifier): Pair<net.minecraft.server.level.ServerLevel, () -> Unit> {
        check(loader.isModLoaded("fantasy")) { "mc.worlds.create() requires the Fantasy mod" }
        return WorldBackend.create(server, id)
    }
    override fun discoverPlugins(): List<Loaded> {
        val found = mutableListOf<Loaded>()
        for (c in FabricLoader.getInstance().getEntrypointContainers("pxignis", IgnisPlugin::class.java)) {
            val mod = c.provider.metadata.id
            try {
                val p = c.entrypoint
                when {
                    !ModuleNames.isValidId(p.id) -> ScriptErrors.error("plugin from mod '$mod'", "invalid plugin id '${p.id}': ids are [a-z0-9_-]+")
                    found.any { it.plugin.id == p.id } -> ScriptErrors.error("plugin from mod '$mod'", "duplicate plugin id '${p.id}'")
                    else -> found += Loaded(p, c.provider.metadata.version.friendlyString, c.provider.findPath("lua-types").orElse(null))
                }
            } catch (t: Throwable) {
                ScriptErrors.error("plugin from mod '$mod'", t)
            }
        }
        return found
    }
}
