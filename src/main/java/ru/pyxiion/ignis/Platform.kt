package ru.pyxiion.ignis

import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Display
import ru.pyxiion.ignis.plugin.PluginManager
import java.nio.file.Path
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.goal.GoalSelector
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate
import com.mojang.brigadier.tree.CommandNode
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemCooldowns

interface IgnisPlatform {
    val configDir: Path
    val gameDir: Path
    val isClient: Boolean
    fun checkPermission(source: SharedSuggestionProvider, name: String, fallback: Int): Boolean
    fun checkPermission(source: ServerPlayer, name: String, fallback: Int): Boolean
    fun tracking(entity: Entity): Collection<ServerPlayer>
    fun commandChildren(node: CommandNode<*>): MutableMap<String, CommandNode<*>>
    fun commandLiterals(node: CommandNode<*>): MutableMap<String, CommandNode<*>>
    fun cooldownRemaining(cooldowns: ItemCooldowns, group: Identifier): Int
    val displayInterpolationStart: EntityDataAccessor<Int>
    fun setDisplayTeleport(display: Display, ticks: Int)
    fun setDisplayBackground(display: Display.TextDisplay, color: Int)
    fun setDisplayLineWidth(display: Display.TextDisplay, width: Int)
    fun goalSelector(mob: Mob): GoalSelector
    fun targetSelector(mob: Mob): GoalSelector
    fun restoreGoals(mob: Mob)
    fun structureEntities(template: StructureTemplate): List<StructureTemplate.StructureEntityInfo>
    fun createWorld(server: MinecraftServer, id: Identifier): Pair<ServerLevel, () -> Unit>
    fun discoverPlugins(): List<PluginManager.Loaded>
}

object Platform {
    lateinit var host: IgnisPlatform
        internal set
}
