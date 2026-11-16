package ru.pyxiion.ignis.api.manager

import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import java.util.UUID

/** Persistent `player.actionBar` texts: sent on change and re-sent every [RESEND_TICKS] ticks, because the client fades it out. */
object ActionBarManager {
    const val RESEND_TICKS = 40

    private val texts = HashMap<UUID, Component>()

    fun current(player: ServerPlayer): Component? = texts[player.uuid]

    fun set(player: ServerPlayer, text: Component) {
        texts[player.uuid] = text
        player.connection.send(ClientboundSetActionBarTextPacket(text))
    }

    fun clear(uuid: UUID) {
        texts.remove(uuid)
    }

    fun tick(server: MinecraftServer) {
        if (texts.isEmpty() || server.tickCount % RESEND_TICKS != 0) return
        for ((uuid, text) in texts.entries.toList()) {
            val player = server.playerList.getPlayer(uuid)
            if (player == null) texts.remove(uuid) else player.connection.send(ClientboundSetActionBarTextPacket(text))
        }
    }

    fun closeAll() {
        texts.clear()
    }
}
