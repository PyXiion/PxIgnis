package ru.pyxiion.ignis

import net.kyori.adventure.util.TriState
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.core.registries.Registries
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.WorldCreator
import org.bukkit.craftbukkit.CraftWorld
import org.bukkit.generator.ChunkGenerator
import java.nio.file.Files

/** Experimental: keep this behind the Paper adapter until lifecycle parity is tested. */
internal object PaperWorldBackend {
    private val voidGenerator = object : ChunkGenerator() {
        override fun getFixedSpawnLocation(world: org.bukkit.World, random: java.util.Random) =
            org.bukkit.Location(world, 0.5, 80.0, 0.5)
        override fun shouldGenerateNoise() = false
        override fun shouldGenerateSurface() = false
        override fun shouldGenerateCaves() = false
        override fun shouldGenerateDecorations() = false
        override fun shouldGenerateMobs() = false
        override fun shouldGenerateStructures() = false
    }

    fun create(server: MinecraftServer, id: Identifier): Pair<ServerLevel, () -> Unit> {
        require(id.namespace == "pxignis_runtime" && Regex("room_[0-9a-f]{32}").matches(id.path))
        val key = NamespacedKey(id.namespace, id.path)
        val root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
        val expected = server.storageSource.getDimensionPath(ResourceKey.create(Registries.DIMENSION, id))
            .toAbsolutePath().normalize()
        check(expected == root.resolve("dimensions").resolve(id.namespace).resolve(id.path))
        check(!Files.exists(expected, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        check(Bukkit.getWorld(key) == null)
        val world = WorldCreator(key)
            .generator(voidGenerator).generateStructures(false).keepSpawnLoaded(TriState.FALSE)
            .createWorld() as? CraftWorld ?: error("Paper could not create runtime world $id")
        world.isAutoSave = false
        val actual = world.worldPath.toAbsolutePath().normalize()
        return world.handle to {
            check(Bukkit.unloadWorld(world, false)) { "Paper refused to unload runtime world $id" }
            // Never delete an ordinary world if Paper moves its layout or an external plugin redirects it.
            if (actual == expected && Files.isDirectory(actual, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                actual.toRealPath() == root.toRealPath().resolve(root.relativize(expected))) {
                runCatching {
                    Files.walk(actual).use { entries -> entries.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
                }.onFailure { PxIgnis.logger.warn("Could not remove scratch world {}", id, it) }
            }
        }
    }
}
