package ru.pyxiion.ignis.commands

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.arguments.DoubleArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandBuildContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.arguments.DimensionArgument
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.commands.arguments.GameModeArgument
import net.minecraft.commands.arguments.MessageArgument
import net.minecraft.commands.arguments.TimeArgument
import net.minecraft.commands.arguments.UuidArgument
import net.minecraft.commands.arguments.blocks.BlockStateArgument
import net.minecraft.commands.arguments.coordinates.BlockPosArgument
import net.minecraft.commands.arguments.coordinates.Vec3Argument
import net.minecraft.commands.arguments.item.ItemArgument
import net.minecraft.core.registries.BuiltInRegistries
import ru.pyxiion.ignis.Compat
import ru.pyxiion.ignis.api.Vector
import ru.pyxiion.ignis.api.wrapper.EntityFactory
import ru.pyxiion.ignis.api.wrapper.ItemStackWrap
import ru.pyxiion.ignis.api.wrapper.PlayerWrap
import ru.pyxiion.ignis.api.wrapper.WorldWrap
import ru.pyxiion.ignis.toLuaArray
import ru.pyxiion.ignis.types.LuaArgumentType

object ArgumentTypes {
    private fun type(
        brigadier: (CommandBuildContext) -> ArgumentType<*>,
        get: (CommandContext<CommandSourceStack>, String) -> Any,
    ): LuaArgumentType = object : LuaArgumentType {
        override fun getArg(ctx: CommandContext<CommandSourceStack>, name: String): Any = get(ctx, name)

        override fun brigadierType(context: CommandBuildContext): ArgumentType<*> = brigadier(context)
    }

    private fun simple(brigadier: () -> ArgumentType<*>, get: (CommandContext<CommandSourceStack>, String) -> Any) =
        type({ brigadier() }, get)

    private fun intType(min: Int, max: Int) =
        simple({ IntegerArgumentType.integer(min, max) }) { ctx, name -> IntegerArgumentType.getInteger(ctx, name) }

    private fun doubleType(min: Double, max: Double) =
        simple({ DoubleArgumentType.doubleArg(min, max) }) { ctx, name -> DoubleArgumentType.getDouble(ctx, name) }

    private val builtins: Map<String, LuaArgumentType> = mapOf(
        "text" to simple({ MessageArgument.message() }) { ctx, name ->
            val msg = MessageArgument.getMessage(ctx, name)
            msg.tryCollapseToString() ?: msg.string
        },
        "word" to simple({ StringArgumentType.word() }) { ctx, name -> StringArgumentType.getString(ctx, name) },
        "player" to simple({ EntityArgument.player() }) { ctx, name ->
            PlayerWrap.wrap(EntityArgument.getPlayer(ctx, name))
        },
        "entity" to simple({ EntityArgument.entity() }) { ctx, name ->
            EntityFactory.wrap(EntityArgument.getEntity(ctx, name))
        },
        "players" to simple({ EntityArgument.players() }) { ctx, name ->
            EntityArgument.getPlayers(ctx, name).map { PlayerWrap.wrap(it) }.toLuaArray()
        },
        "entities" to simple({ EntityArgument.entities() }) { ctx, name ->
            EntityArgument.getEntities(ctx, name).map { EntityFactory.wrap(it) }.toLuaArray()
        },
        "int" to intType(Int.MIN_VALUE, Int.MAX_VALUE),
        "double" to doubleType(-Double.MAX_VALUE, Double.MAX_VALUE),
        "bool" to simple({ BoolArgumentType.bool() }) { ctx, name -> BoolArgumentType.getBool(ctx, name) },
        "block_pos" to simple({ BlockPosArgument.blockPos() }) { ctx, name ->
            val pos = BlockPosArgument.getBlockPos(ctx, name)
            Vector.of(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble()).toLuaValue()
        },
        "item" to type({ ItemArgument.item(it) }) { ctx, name ->
            ItemStackWrap.wrap(Compat.itemStackOf(ItemArgument.getItem(ctx, name)))
        },
        "block" to type({ BlockStateArgument.block(it) }) { ctx, name ->
            BuiltInRegistries.BLOCK.getKey(BlockStateArgument.getBlock(ctx, name).state.block).toString()
        },
        "vec3" to simple({ Vec3Argument.vec3() }) { ctx, name ->
            val v = Vec3Argument.getVec3(ctx, name)
            Vector.of(v.x, v.y, v.z).toLuaValue()
        },
        "time" to simple({ TimeArgument.time() }) { ctx, name -> IntegerArgumentType.getInteger(ctx, name) },
        "dimension" to simple({ DimensionArgument.dimension() }) { ctx, name ->
            WorldWrap.wrap(DimensionArgument.getDimension(ctx, name))
        },
        "gamemode" to simple({ GameModeArgument.gameMode() }) { ctx, name ->
            GameModeArgument.getGameMode(ctx, name).getName()
        },
        "uuid" to simple({ UuidArgument.uuid() }) { ctx, name -> UuidArgument.getUuid(ctx, name).toString() },
    )

    /** The built-in type names; [CommandSyntax] accepts exactly these (see ArgumentTypesTest). */
    internal val builtinNames: Set<String> get() = builtins.keys

    /** A built-in type, with its range for `int(min,max)`. `choice=…` never gets here: [generateCommandPaths] turns it into literals. */
    fun resolveType(typeDef: String): LuaArgumentType {
        val spec = parseTypeSpec(typeDef)
        val min = spec.min
        val max = spec.max
        if (min != null && max != null) {
            return if (spec.name == "int") intType(min.toInt(), max.toInt()) else doubleType(min, max)
        }
        return builtins.getValue(spec.name)
    }
}
