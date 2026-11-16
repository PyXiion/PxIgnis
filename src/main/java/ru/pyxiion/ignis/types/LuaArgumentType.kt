package ru.pyxiion.ignis.types

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandBuildContext
import net.minecraft.commands.CommandSourceStack

interface LuaArgumentType {
    fun getArg(ctx: CommandContext<CommandSourceStack>, name: String): Any
    fun brigadierType(context: CommandBuildContext): ArgumentType<*>
}
