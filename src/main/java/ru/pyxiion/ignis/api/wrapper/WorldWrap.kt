package ru.pyxiion.ignis.api.wrapper

import ru.pyxiion.ignis.Platform
import ru.pyxiion.ignis.wrapObject
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.exceptions.CommandSyntaxException
import net.minecraft.commands.arguments.selector.EntitySelectorParser
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.Mob
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceKey
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundSource
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.level.Level
import net.minecraft.world.level.border.WorldBorder
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.Varargs
import ru.pyxiion.luanova.vm2.lib.VarArgFunction
import ru.pyxiion.ignis.Compat
import ru.pyxiion.ignis.api.ParticleLib
import ru.pyxiion.ignis.api.MetaTableRegistry
import ru.pyxiion.ignis.api.Vector.Companion.toBlockPos
import ru.pyxiion.ignis.api.Vector.Companion.toVec3d
import ru.pyxiion.ignis.api.manager.HologramManager
import ru.pyxiion.ignis.api.DisplayLib
import ru.pyxiion.ignis.api.manager.RegionManager
import ru.pyxiion.ignis.lookup
import ru.pyxiion.ignis.api.util.BlockStateCodec
import ru.pyxiion.ignis.luaTableOf
import ru.pyxiion.ignis.unwrapOrNull
import ru.pyxiion.ignis.api.util.metaTable
import ru.pyxiion.ignis.api.util.performRaycast
import ru.pyxiion.ignis.api.util.broadcastTo
import ru.pyxiion.ignis.api.util.checkOverlay
import ru.pyxiion.ignis.toLuaArray
import ru.pyxiion.ignis.unwrap
import java.util.*

object WorldWrap {

    fun wrap(world: ServerLevel): LuaValue {
        val table = wrapObject(MetaTableRegistry.WORLD, "world", world)
        ru.pyxiion.ignis.api.RuntimeWorlds.track(world, table)
        return table
    }

    private val BUILT = metaTable<ServerLevel> {
        prop("id") { LuaValue.valueOf(dimension().identifier().toString()) }
        method("close") { args -> ru.pyxiion.ignis.api.RuntimeWorlds.close(args.arg1()) }
        prop("name") { LuaValue.valueOf(dimension().identifier().path) }
        prop(
            "time",
            get = { LuaValue.valueOf(Compat.getDayTime(this).toDouble()) },
            set = { v -> Compat.setDayTime(this, v.tolong()) }
        )
        prop(
            "raining",
            get = { LuaValue.valueOf(Compat.isRainingFlag(this)) },
            set = { v ->
                // Без дождя грозы не бывает.
                if (v.toboolean()) Compat.setWeather(this, 0, 6000, true, Compat.isThunderingFlag(this))
                else Compat.setWeather(this, 0, 0, false, false)
            }
        )
        prop(
            "thundering",
            get = { LuaValue.valueOf(Compat.isThunderingFlag(this)) },
            set = { v ->
                if (v.toboolean()) Compat.setWeather(this, 0, 6000, true, true)
                else Compat.setWeather(this, 0, 0, Compat.isRainingFlag(this), false)
            }
        )
        propWithTable("players") { PlayerWrap.wrapAll(players()) }
        prop("regions") {
            RegionManager.all(this).map(RegionWrap::wrap).toLuaArray()
        }

        // world:spawn(entityId, pos, overrides?)
        method("spawn") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val entityId = args.arg(2).checkjstring()
            val pos = args.arg(3).toVec3d()
            val overrides = if (args.narg() >= 4) args.arg(4).checktable() else null

            val entityType = BuiltInRegistries.ENTITY_TYPE.lookup("Сущность", entityId)

            val entity = entityType.create(w, EntitySpawnReason.COMMAND)
                ?: throw LuaError("Не удалось создать сущность '$entityId'")

            entity.setPos(pos.x, pos.y, pos.z)
            overrides?.let { applyOverrides(entity, it) }

            if (!w.addFreshEntity(entity)) return@method LuaValue.NIL

            EntityFactory.wrap(entity)
        }

        // world:spawnHologram(pos, text, opts?)
        method("spawnHologram") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toVec3d()
            val text = args.arg(3).checkjstring()
            val opts = if (args.narg() >= 4) args.arg(4).checktable() else null

            val entity = Compat.textDisplayType().create(w, EntitySpawnReason.COMMAND)
                ?: throw LuaError("Не удалось создать text_display")

            entity.setPos(pos.x, pos.y, pos.z)
            entity.text = Component.literal(text)
            entity.billboardConstraints = Display.BillboardConstraints.CENTER
            Platform.host.setDisplayBackground(entity, HologramDefaults.BACKGROUND)
            Platform.host.setDisplayLineWidth(entity, HologramDefaults.LINE_WIDTH)

            // Registered before it is added: ENTITY_LOAD discards tagged displays this runtime does not know.
            val hologram = HologramManager.create(entity)
            val lua = hologram.toLuaValue()
            // Options go through the same setters as hologram properties. A bad option must not leave a
            // registered hologram behind.
            try {
                opts?.let { o ->
                    for (key in HologramWrapper.OPTION_KEYS) {
                        val v = o.get(key)
                        if (!v.isnil()) lua.set(key, v)
                    }
                }
            } catch (e: Throwable) {
                hologram.destroy()
                throw e
            }

            if (!w.addFreshEntity(entity)) {
                hologram.destroy()
                return@method LuaValue.NIL
            }

            lua
        }

        // world:display(kind, pos, props?) -> virtual (packet-only) display entity
        method("display") { args ->
            val w = args.arg(1).checktable().unwrap<ServerLevel>()
            val kind = args.arg(2).checkjstring()
            val pos = args.arg(3).toVec3d()
            val props = args.arg(4).let { if (it.isnil()) null else it.checktable() }
            DisplayLib.spawn(w, kind, pos, props).lua
        }

        // world:captureStructure(pos1, pos2, { entities = false, ignore = blockId }) -> structure
        method("captureStructure") { args ->
            val w = args.arg(1).checktable().unwrap<ServerLevel>()
            val a = args.arg(2).toBlockPos()
            val b = args.arg(3).toBlockPos()
            val opts = args.arg(4)
            if (!opts.isnil() && !opts.istable()) throw LuaError("captureStructure: options must be a table")
            var entities = false
            var ignore = emptyList<net.minecraft.world.level.block.Block>()
            if (opts.istable()) {
                for (key in opts.checktable().keys()) {
                    if (key.tojstring() !in setOf("entities", "ignore")) {
                        throw LuaError("captureStructure: unknown option '${key.tojstring()}' (known: entities, ignore)")
                    }
                }
                val e = opts.get("entities")
                if (!e.isnil()) {
                    if (!e.isboolean()) throw LuaError("captureStructure: entities must be a boolean")
                    entities = e.toboolean()
                }
                val i = opts.get("ignore")
                if (!i.isnil()) ignore = listOf(BuiltInRegistries.BLOCK.lookup("Блок", i.checkjstring()))
            }
            val box = try {
                ru.pyxiion.ignis.api.util.StructureCapture.box(a.x, a.y, a.z, b.x, b.y, b.z)
            } catch (e: IllegalArgumentException) {
                throw LuaError(e.message)
            }
            val template = net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate()
            template.fillFromWorld(
                w, BlockPos(box.minX, box.minY, box.minZ),
                net.minecraft.core.Vec3i(box.sizeX, box.sizeY, box.sizeZ), entities, ignore,
            )
            StructureWrap.wrap(template)
        }

        // world:setBlock(pos, blockId)
        method("setBlock") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val block = BuiltInRegistries.BLOCK.lookup("Блок", args.arg(3).checkjstring())

            w.setBlock(pos, block.defaultBlockState(), 0x03)
            LuaValue.NIL
        }

        // world:isSolid(pos) / isPassable(pos): the collision shape of the block state
        method("isSolid") { args ->
            val w = args.arg(1).checktable().unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            LuaValue.valueOf(!w.getBlockState(pos).getCollisionShape(w, pos).isEmpty)
        }

        method("isPassable") { args ->
            val w = args.arg(1).checktable().unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            LuaValue.valueOf(w.getBlockState(pos).getCollisionShape(w, pos).isEmpty)
        }

        // world:hasBlockTag(pos, "minecraft:climbable")
        method("hasBlockTag") { args ->
            val w = args.arg(1).checktable().unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val name = args.arg(3).checkjstring().removePrefix("#")
            val id = Identifier.tryParse(if (':' in name) name else "minecraft:$name")
                ?: throw LuaError("hasBlockTag: bad tag id '$name'")
            LuaValue.valueOf(w.getBlockState(pos).`is`(net.minecraft.tags.TagKey.create(Registries.BLOCK, id)))
        }

        // world:breakBlock(pos, { drops = false, effects = true }) -> broke
        method("breakBlock") { args ->
            val w = args.arg(1).checktable().unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val opts = args.arg(3)
            val drops = opts.istable() && opts.get("drops").toboolean()
            val effects = !opts.istable() || opts.get("effects").let { it.isnil() || it.toboolean() }
            val state = w.getBlockState(pos)
            when {
                state.isAir -> LuaValue.FALSE
                effects -> LuaValue.valueOf(w.destroyBlock(pos, drops))
                else -> {
                    if (drops) net.minecraft.world.level.block.Block.dropResources(state, w, pos, w.getBlockEntity(pos))
                    LuaValue.valueOf(w.setBlock(pos, state.fluidState.createLegacyBlock(), 3))
                }
            }
        }

        // world:setBreakProgress(pos, stage, sourceId?): crack overlay 0..9, nil/-1 clears
        method("setBreakProgress") { args ->
            val w = args.arg(1).checktable().unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val stage = if (args.arg(3).isnil()) -1 else args.arg(3).checkint()
            if (stage !in -1..9) throw LuaError("setBreakProgress: stage must be 0..9, or -1/nil to clear, got $stage")
            val source = args.arg(4)
            val key = if (source.isnil()) "pos:${pos.asLong()}" else "src:${source.tojstring()}"
            // a stable id per source (or per position) in a range real entities do not reach
            w.destroyBlockProgress((key.hashCode() and 0x3FFFFFFF) or 0x40000000, pos, stage)
            LuaValue.NIL
        }

        // world:getBlock(pos) -> blockId
        method("getBlock") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val block = w.getBlockState(pos).block
            LuaValue.valueOf(BuiltInRegistries.BLOCK.getKey(block).toString())
        }

        // world:getBlockState(pos) -> { id, properties }
        method("getBlockState") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val state = w.getBlockState(pos)
            BlockStateCodec.stateToTable(state)
        }

        // world:setBlockState(pos, { id, properties })
        method("setBlockState") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val tbl = args.arg(3).checktable()

            val block = BuiltInRegistries.BLOCK.lookup("Блок", tbl.get("id").checkjstring())

            val state = if (tbl.get("properties").istable()) {
                BlockStateCodec.applyProperties(block, tbl.get("properties").checktable())
            } else {
                block.defaultBlockState()
            }

            w.setBlock(pos, state, 0x03)
            LuaValue.NIL
        }

        // world:fill(posA, posB, blockId)
        method("fill") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos1 = args.arg(2).toBlockPos()
            val pos2 = args.arg(3).toBlockPos()
            val block = BuiltInRegistries.BLOCK.lookup("Блок", args.arg(4).checkjstring())

            val minX = Math.min(pos1.x, pos2.x)
            val minY = Math.min(pos1.y, pos2.y)
            val minZ = Math.min(pos1.z, pos2.z)
            val maxX = Math.max(pos1.x, pos2.x)
            val maxY = Math.max(pos1.y, pos2.y)
            val maxZ = Math.max(pos1.z, pos2.z)

            val volume = (maxX - minX + 1L) * (maxY - minY + 1L) * (maxZ - minZ + 1L)
            if (volume > 32768) {
                throw LuaError("fill: объём ($volume) превышает максимум (32768)")
            }

            val state = block.defaultBlockState()
            for (pos in BlockPos.betweenClosed(BlockPos(minX, minY, minZ), BlockPos(maxX, maxY, maxZ))) {
                w.setBlock(pos, state, 0x02)
            }
            LuaValue.NIL
        }

        // world:emit(particle, pos, opts?)
        method("emit") { args ->
            ParticleLib.emit(args.arg(1).checktable().unwrap<ServerLevel>(), args)
            LuaValue.NIL
        }

        // world:emitMany(particle, positions, opts?)
        method("emitMany") { args ->
            ParticleLib.emitMany(args.arg(1).checktable().unwrap<ServerLevel>(), args)
            LuaValue.NIL
        }

        // world:playSound(soundId, pos, voulme?, pitch?)
        method("playSound") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val id = args.arg(2).checkjstring()
            val pos = args.arg(3).toVec3d()
            val volume = args.arg(4).optdouble(1.0).toFloat()
            val pitch = args.arg(5).optdouble(1.0).toFloat()

            val key = ResourceKey.create(Registries.SOUND_EVENT, Identifier.parse(id))
            val sound = BuiltInRegistries.SOUND_EVENT.getValue(key)
                ?: throw LuaError("Звук '$id' не найден")

            w.playSound(null, pos.x, pos.y, pos.z, sound, SoundSource.PLAYERS, volume, pitch)
            LuaValue.NIL
        }

        // world:getEntities(pos, radius, type?) -> {entity,...}
        method("getEntities") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toVec3d()
            val radius = args.arg(3).checkdouble()
            val typeFilter = if (args.narg() >= 4 && args.arg(4).isstring()) args.arg(4).tojstring() else null

            val box = AABB(
                pos.x - radius, pos.y - radius, pos.z - radius,
                pos.x + radius, pos.y + radius, pos.z + radius
            )

            val nearby = w.getEntities(null, box)

            val entities = if (typeFilter != null) {
                val targetType = BuiltInRegistries.ENTITY_TYPE.lookup("Тип сущности", typeFilter)
                nearby.filter { it.type == targetType }
            } else {
                nearby
            }

            entities.map(EntityFactory::wrap).toLuaArray()
        }

        // world:raycast(start, dir, range, fluids?, entities?)
        method("raycast") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val start = args.arg(2).toVec3d()
            val dir = args.arg(3).toVec3d()
            val range = args.arg(4).checkdouble()
            val includeFluids = args.arg(5).optboolean(false)
            val includeEntities = args.arg(6).optboolean(true)

            val dirNorm = dir.normalize()
            val end = Vec3(start.x + dirNorm.x * range, start.y + dirNorm.y * range, start.z + dirNorm.z * range)

            performRaycast(
                start,
                end,
                range,
                includeFluids,
                includeEntities,
                w,
                null
            )
        }

        // world:broadcastInRange(text, pos, range, overlay?)
        method("broadcastInRange") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val text = args.arg(2).checkjstring()
            val pos = args.arg(3).toVec3d()
            val range = args.arg(4).checkdouble()
            val overlay = checkOverlay(args.arg(5), "world:broadcastInRange")

            val rangeSquare = range * range
            broadcastTo(w.players().filter { it.distanceToSqr(pos) < rangeSquare }, text, overlay)
            LuaValue.NIL
        }

        // world:getBiome(pos) -> string?
        method("getBiome") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toBlockPos()
            val biome = w.getBiome(pos)
            val biomeId = biome.unwrapKey().map { it.identifier().toString() }.orElse(null)
            if (biomeId != null) LuaValue.valueOf(biomeId) else LuaValue.NIL
        }

        // world:getBorder() -> { center, size, damage, ... }
        method("getBorder") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val border = w.worldBorder

            val meta = LuaTable()
            // border:setSize(n): arg 1 is the border itself
            val setSizeFn = object : VarArgFunction() {
                override fun invoke(va: Varargs): Varargs {
                    border.setSize(va.arg(2).checkdouble())
                    return LuaValue.NIL
                }
            }
            val indexFn = object : VarArgFunction() {
                override fun invoke(va: Varargs): Varargs {
                    when (va.arg(2).tojstring()) {
                        "center" -> return luaTableOf(
                            "x" to LuaValue.valueOf(border.centerX),
                            "z" to LuaValue.valueOf(border.centerZ),
                        )
                        "size" -> return LuaValue.valueOf(border.size)
                        "damage" -> return LuaValue.valueOf(border.damagePerBlock)
                        "warningTime" -> return LuaValue.valueOf(border.warningTime)
                        "warningBlocks" -> return LuaValue.valueOf(border.warningBlocks)
                        "damageThreshold" -> return LuaValue.valueOf(border.safeZone)
                        "setSize" -> return setSizeFn
                    }
                    return LuaValue.NIL
                }
            }
            meta.set("__index", indexFn)

            val newIndexFn = object : VarArgFunction() {
                override fun invoke(va: Varargs): Varargs {
                    val key = va.arg(2).tojstring()
                    val value = va.arg(3)
                    when (key) {
                        "center" -> {
                            val t = value.checktable()
                            border.setCenter(
                                t.get("x").optdouble(0.0),
                                t.get("z").optdouble(0.0),
                            )
                        }
                        "size" -> border.setSize(value.todouble())
                        "damage" -> border.damagePerBlock = value.todouble()
                        "warningTime" -> border.warningTime = value.toint()
                        "warningBlocks" -> border.warningBlocks = value.toint()
                        "damageThreshold" -> border.safeZone = value.todouble()
                        else -> throw LuaError("world border: неизвестное поле '$key'")
                    }
                    return LuaValue.NIL
                }
            }
            meta.set("__newindex", newIndexFn)

            val t = LuaTable()
            t.setmetatable(meta)
            t
        }

        // world:explode(pos, power, opts?)
        method("explode") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toVec3d()
            val power = args.arg(3).checkdouble().toFloat()
            val opts = if (args.narg() >= 4 && args.arg(4).istable()) args.arg(4).checktable() else null

            val fire = opts?.get("fire")?.optboolean(false) ?: false
            val destruction = opts?.get("destruction")?.optjstring("break") ?: "break"
            val sourceType = try {
                Level.ExplosionInteraction.valueOf(destruction.uppercase())
            } catch (_: Exception) {
                Level.ExplosionInteraction.BLOCK
            }

            w.explode(null, pos.x, pos.y, pos.z, power, fire, sourceType)
            LuaValue.NIL
        }

        // world:strike(pos, opts?)
        method("strike") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val pos = args.arg(2).toVec3d()
            val opts = if (args.narg() >= 3 && args.arg(3).istable()) args.arg(3).checktable() else null

            val bolt = Compat.lightningBoltType().create(w, EntitySpawnReason.COMMAND)
                ?: throw LuaError("Не удалось создать молнию")
            bolt.setPos(pos.x, pos.y, pos.z)
            bolt.setVisualOnly(opts?.get("effect")?.optboolean(false) ?: false)
            w.addFreshEntity(bolt)
            LuaValue.NIL
        }

        // world:createRegion(posA, posB) -> region
        method("createRegion") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            if (args.narg() < 3) throw LuaError("createRegion: ожидается (posA, posB)")
            val a = args.arg(2).toVec3d()
            val b = args.arg(3).toVec3d()
            RegionWrap.wrap(RegionManager.create(w, a, b))
        }

        // world:getRegion(id) -> region?
        method("getRegion") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            require(args.narg() == 2) { "getRegion(id) requires 1 argument" }
            val id = args.arg(2).checkint()
            val r = RegionManager.get(id)
            if (r != null && r.world === w) RegionWrap.wrap(r) else LuaValue.NIL
        }

        // world:getRegionsAt(pos) -> {region,...}
        method("getRegionsAt") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            require(args.narg() == 2) { "getRegionsAt(pos) requires 1 argument" }
            val pos = args.arg(2).toVec3d()
            RegionManager.getAt(w, pos).map(RegionWrap::wrap).toLuaArray()
        }

        // world:getEntitiesBySelector(selector, opts?) -> {entity,...}
        method("getEntitiesBySelector") { args ->
            val self = args.arg(1).checktable()
            val w = self.unwrap<ServerLevel>()
            val selector = args.arg(2).checkjstring()
            val opts = if (args.narg() >= 3 && args.arg(3).istable()) args.arg(3).checktable() else null

            val center = opts?.get("at")?.let { v ->
                if (v.istable()) v.toVec3d() else null
            }
            val sourceEntity = opts?.get("as")?.let { v ->
                if (v.istable()) v.unwrapOrNull<Entity>() else null
            }

            val parsed = try {
                EntitySelectorParser(StringReader(selector), true).parse()
            } catch (e: CommandSyntaxException) {
                throw LuaError("Неверный селектор '$selector': ${e.message}")
            }

            val server = w.server ?: throw LuaError("Мировой сервер недоступен")
            val base = server.createCommandSourceStack().withLevel(w)
            val withPos = if (center != null) base.withPosition(center) else base
            val source = if (sourceEntity != null) withPos.withEntity(sourceEntity) else withPos

            val entities = try {
                parsed.findEntities(source)
            } catch (e: CommandSyntaxException) {
                throw LuaError("Ошибка селектора '$selector': ${e.message}")
            }

            entities.map(EntityFactory::wrap).toLuaArray()
        }
    }

    fun initMeta(meta: LuaTable) {
        BUILT.apply(meta)
    }

    private fun applyOverrides(entity: Entity, overrides: LuaTable) {
        overrides.get("health").let { v ->
            if (v.isnumber() && entity is LivingEntity) {
                val maxAttr = entity.getAttribute(Attributes.MAX_HEALTH)
                if (maxAttr != null) {
                    val desired = v.todouble()
                    if (desired > maxAttr.value) {
                        maxAttr.baseValue = desired
                    }
                }
                entity.health = v.tofloat()
            }
        }
        overrides.get("custom_name").let { v ->
            if (v.isstring()) {
                entity.customName = Component.literal(v.tojstring())
            }
        }
    }

}
