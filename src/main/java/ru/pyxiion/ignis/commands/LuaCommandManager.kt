package ru.pyxiion.ignis.commands

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.tree.LiteralCommandNode
import net.minecraft.commands.CommandBuildContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.MinecraftServer
import ru.pyxiion.ignis.checkPermission
import ru.pyxiion.ignis.Platform
import com.mojang.brigadier.tree.CommandNode
import ru.pyxiion.ignis.types.LuaArgumentType

class LuaCommandManager(
    private val server: MinecraftServer
) {
    private var isRegistered = false
    private val trie = CommandTrie<CommandSourceStack> { source, permission -> source.checkPermission(permission) }
    private var commands = linkedMapOf<String, LiteralCommandNode<CommandSourceStack>>()
    private val aliasOwners = mutableMapOf<String, Any>()
    private val originalNodes = mutableMapOf<String, LiteralCommandNode<CommandSourceStack>>()
    private val buildContext: CommandBuildContext by lazy {
        CommandBuildContext.simple(server.registryAccess(), server.worldData.enabledFeatures())
    }

    /** Scripts may register commands from the start of a script load until [registerAll]. */
    val open: Boolean get() = !isRegistered

    /** Root names of the commands scripts registered. */
    val commandNames: Set<String> get() = commands.keys

    companion object {
        val RESERVED_COMMANDS = setOf(
            "ignis", "stop", "reload", "op", "deop",
            "ban", "ban-ip", "pardon", "pardon-ip",
            "save-all", "save-on", "save-off",
            "whitelist"
        )
    }

    fun brigadierType(type: LuaArgumentType): ArgumentType<*> = type.brigadierType(buildContext)

    /**
     * Adds a handle's paths, or nothing at all. [rootNames] are the root literal and the aliases of the top-level
     * command [rootOwner]: they must not be reserved, and an alias belongs to one top-level command. [entries]
     * may be empty (a handle that only groups subcommands).
     */
    fun add(rootOwner: Any, rootNames: List<String>, entries: List<CommandTrie.Entry<CommandSourceStack>>) {
        check(open) { REGISTER_LATE }
        for (name in rootNames) {
            require(name !in RESERVED_COMMANDS) { "Command '/$name' is reserved and cannot be overridden by scripts" }
        }
        for (alias in rootNames.drop(1)) {
            val owner = aliasOwners[alias]
            require(owner == null || owner === rootOwner) { "Alias '$alias' already belongs to another command" }
        }
        trie.add(entries)
        rootNames.drop(1).forEach { aliasOwners[it] = rootOwner }
    }

    fun registerAll() {
        check(!isRegistered) { "You can't register commands twice" }
        isRegistered = true
        commands = LinkedHashMap(trie.build())
        val dispatcher = server.commands.dispatcher
        val root = dispatcher.root
        commands.forEach { (k, v) ->
            if (Platform.host.commandChildren(root).containsKey(k)) {
                originalNodes.putIfAbsent(k, Platform.host.commandChildren(root)[k] as LiteralCommandNode<CommandSourceStack>)
                detach(root, k)
            }
            dispatcher.root.addChild(v)
        }
        updateCommandLists()
    }

    fun clear() {
        val root = server.commands.dispatcher.root

        if (isRegistered) {
            commands.forEach { (k, _) ->
                detach(root, k)
            }
            originalNodes.forEach { (name, original) ->
                attach(root, name, original)
            }
            originalNodes.clear()
        }
        isRegistered = false

        commands = linkedMapOf()
        trie.clear()
        aliasOwners.clear()
        updateCommandLists()
    }

    private fun updateCommandLists() {
        val cmdManager = server.commands
        server.playerList.players.forEach {
            cmdManager.sendCommands(it)
        }
    }

    /** Removes the root literal [name] from the dispatcher, so a script command can take its place. */
    private fun detach(root: CommandNode<CommandSourceStack>, name: String) {
        Platform.host.commandChildren(root).remove(name)
        Platform.host.commandLiterals(root).remove(name)
    }

    /** Puts [node] back under the root literal [name]. */
    private fun attach(root: CommandNode<CommandSourceStack>, name: String, node: LiteralCommandNode<CommandSourceStack>) {
        Platform.host.commandChildren(root)[name] = node
        Platform.host.commandLiterals(root)[name] = node
    }
}

const val REGISTER_LATE = "register/sub can only be called while scripts load"
