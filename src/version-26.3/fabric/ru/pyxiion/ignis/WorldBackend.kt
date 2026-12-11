package ru.pyxiion.ignis

import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import xyz.nucleoid.fantasy.Fantasy
import xyz.nucleoid.fantasy.RuntimeLevelConfig
import xyz.nucleoid.fantasy.util.VoidChunkGenerator

/** The Fantasy API was renamed between the two supported Minecraft versions. */
internal object WorldBackend {
    fun create(server: MinecraftServer, id: Identifier): Pair<ServerLevel, () -> Unit> {
        val config = RuntimeLevelConfig().setGenerator(VoidChunkGenerator(server))
        val handle = Fantasy.get(server).openTemporaryLevel(id, config)
        handle.setTickWhenEmpty(false)
        return handle.asLevel() to handle::delete
    }
}
