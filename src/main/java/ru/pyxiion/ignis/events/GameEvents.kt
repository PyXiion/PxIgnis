package ru.pyxiion.ignis.events

import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.Tag
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.ignis.EventBus
import ru.pyxiion.ignis.EventResult
import ru.pyxiion.ignis.PxIgnis
import ru.pyxiion.ignis.api.ConnectGate
import ru.pyxiion.ignis.api.DialogApi
import ru.pyxiion.ignis.api.Vector
import ru.pyxiion.ignis.api.util.Slots
import ru.pyxiion.ignis.api.wrapper.EntityFactory
import ru.pyxiion.ignis.api.wrapper.ItemStackWrap
import ru.pyxiion.ignis.api.wrapper.PlayerWrap
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.toLuaArray

/**
 * Turns Minecraft callbacks into [GlobalEvents]. Each function returns true when the action may go ahead
 * (for cancellable events) and does nothing before the scripts are loaded.
 */
object GameEvents {
    private val bus: EventBus?
        get() = PxIgnis.runtimeOrNull?.eventManager

    private fun post(event: String, fill: (LuaTable) -> Unit): EventResult = bus?.post(event, fill) ?: EventResult.NONE

    private fun allowed(event: String, fill: (LuaTable) -> Unit): Boolean = !post(event, fill).cancelled

    private operator fun LuaTable.set(key: String, value: LuaValue) = rawset(key, value)

    private fun damageType(source: DamageSource): LuaValue = LuaValue.valueOf(source.msgId.substringAfterLast("."))
    private fun hand(hand: InteractionHand): LuaValue = LuaValue.valueOf(if (hand == InteractionHand.MAIN_HAND) "main" else "off")
    private fun item(stack: ItemStack): LuaValue = if (stack.isEmpty) LuaValue.NIL else ItemStackWrap.wrap(stack)
    private fun copied(stack: ItemStack?): LuaValue = if (stack == null || stack.isEmpty) LuaValue.NIL else ItemStackWrap.wrap(stack.copy())
    private fun pos(pos: BlockPos): LuaValue = Vector.of(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble()).toLuaValue()
    private fun vec(v: Vec3): LuaValue = Vector.fromMc(v).toLuaValue()

    /** Sets `e.entity`, plus `e.player` (the same object) when the entity is a player. */
    private fun LuaTable.entity(entity: Entity) {
        val w = EntityFactory.wrap(entity)
        this["entity"] = w
        if (entity is ServerPlayer) this["player"] = w
    }

    // --- player ---------------------------------------------------------------------------------------------

    /** `player.connect`: a client in configuration, before it has a player. */
    fun connect(gate: ConnectGate): EventResult = post("player.connect") {
        it["connection"] = gate.wrapper ?: LuaValue.NIL
    }

    /** `player.login`: returns the kick message, or null when the player may join. */
    fun login(player: ServerPlayer): String? {
        val r = post("player.login") { it["player"] = PlayerWrap.wrap(player) }
        return if (r.cancelled) r.reason ?: "You are not allowed to join this server" else null
    }

    fun join(player: ServerPlayer) = post("player.join") { it["player"] = PlayerWrap.wrap(player) }

    fun leave(player: ServerPlayer) = post("player.leave") { it["player"] = PlayerWrap.wrap(player) }

    fun respawn(player: ServerPlayer, alive: Boolean) = post("player.respawn") {
        it["player"] = PlayerWrap.wrap(player)
        it["alive"] = LuaValue.valueOf(alive)
    }

    fun chat(player: ServerPlayer, message: String) = allowed("player.chat") {
        it["player"] = PlayerWrap.wrap(player)
        it["message"] = LuaValue.valueOf(message)
    }

    fun move(player: ServerPlayer, from: Vec3, to: Vec3) = post("player.move") {
        it["player"] = PlayerWrap.wrap(player)
        it["from"] = vec(from)
        it["to"] = vec(to)
    }

    fun useItem(player: ServerPlayer, hand: InteractionHand) = allowed("player.use_item") {
        val stack = player.getItemInHand(hand)
        it["player"] = PlayerWrap.wrap(player)
        it["hand"] = hand(hand)
        it["item"] = item(stack)
        it["itemId"] = LuaValue.valueOf(BuiltInRegistries.ITEM.getKey(stack.item).toString())
    }

    fun attack(player: ServerPlayer, target: Entity) = allowed("player.attack") {
        it["player"] = PlayerWrap.wrap(player)
        it["target"] = EntityFactory.wrap(target)
    }

    fun interact(player: ServerPlayer, target: Entity, hand: InteractionHand) = allowed("player.interact") {
        it["player"] = PlayerWrap.wrap(player)
        it["target"] = EntityFactory.wrap(target)
        it["hand"] = hand(hand)
    }

    fun kill(player: ServerPlayer, target: Entity, source: DamageSource) = post("player.kill") {
        it["player"] = PlayerWrap.wrap(player)
        it["target"] = EntityFactory.wrap(target)
        it["source"] = damageType(source)
    }

    @JvmStatic
    fun consume(entity: LivingEntity, stack: ItemStack): Boolean {
        if (entity !is ServerPlayer) return true
        return allowed("player.consume") {
            it["player"] = PlayerWrap.wrap(entity)
            it["item"] = ItemStackWrap.wrap(stack)
        }
    }

    @JvmStatic
    fun pickup(player: ServerPlayer, stack: ItemStack) = allowed("player.pickup") {
        it["player"] = PlayerWrap.wrap(player)
        it["item"] = ItemStackWrap.wrap(stack)
        it["count"] = LuaValue.valueOf(stack.count)
    }

    /** A dialog button with a `custom` action. [payload] is the compound of the action's inputs, if any. */
    @JvmStatic
    fun customClick(player: ServerPlayer, id: Identifier, payload: Tag?) = post("player.custom_click") {
        it["player"] = PlayerWrap.wrap(player)
        it["id"] = LuaValue.valueOf(id.toString())
        it["payload"] = if (payload == null) LuaValue.NIL else DialogApi.payloadToLua(payload)
    }

    @JvmStatic
    fun drop(player: ServerPlayer, stack: ItemStack, count: Int) = allowed("player.drop") {
        it["player"] = PlayerWrap.wrap(player)
        it["item"] = ItemStackWrap.wrap(stack)
        it["count"] = LuaValue.valueOf(count)
    }

    /**
     * `player.swap_hands`: the swap-offhand key (F) in the world, before the hands are exchanged. `main` and `off`
     * are copies of what each hand holds now. Cancelling leaves both hands as they are.
     */
    @JvmStatic
    fun swapHands(player: ServerPlayer) = allowed("player.swap_hands") {
        it["player"] = PlayerWrap.wrap(player)
        it["main"] = copied(player.mainHandItem)
        it["off"] = copied(player.offhandItem)
    }

    /**
     * `player.held_slot`: the selected hotbar slot changes (number keys, the wheel). [from] and [to] are the slots
     * 0-8 before and after. Returns false when a handler cancelled the change. Nothing is built unless a handler listens.
     */
    @JvmStatic
    fun heldSlot(player: ServerPlayer, from: Int, to: Int): Boolean {
        val b = bus ?: return true
        if (!b.hasHandlers("player.held_slot")) return true
        return !b.post("player.held_slot") {
            it["player"] = PlayerWrap.wrap(player)
            it["from"] = LuaValue.valueOf(from)
            it["to"] = LuaValue.valueOf(to)
        }.cancelled
    }

    /**
     * `player.container_click`: a click in any open menu, before vanilla applies it. Called by
     * [ru.pyxiion.ignis.api.manager.ContainerManager.shouldAllowClick] for every menu, the player's own inventory
     * included. `e.slot` is 1-based and nil outside the window; the other fields are documented in events.md.
     */
    fun containerClick(player: ServerPlayer, menu: AbstractContainerMenu, slot: Int, button: Int, action: Enum<*>) =
        allowed("player.container_click") {
            val inWindow = slot >= 0 && slot < menu.slots.size
            val clicked = if (inWindow) menu.getSlot(slot) else null
            val type = action.name
            val swap = type == "SWAP" && (button in 0..8 || button == 40)
            it["player"] = PlayerWrap.wrap(player)
            it["slot"] = if (inWindow) LuaValue.valueOf(Slots.toLua(slot)) else LuaValue.NIL
            it["clickType"] = LuaValue.valueOf(type.lowercase())
            it["slotItem"] = copied(clicked?.item)
            it["cursorItem"] = copied(menu.carried)
            it["inPlayer"] = LuaValue.valueOf(clicked != null && clicked.container === player.inventory)
            it["swapItem"] = if (swap) copied(player.inventory.getItem(button)) else LuaValue.NIL
            it["playerMenu"] = LuaValue.valueOf(menu === player.inventoryMenu)
        }

    // --- blocks ---------------------------------------------------------------------------------------------

    fun useBlock(player: ServerPlayer, hand: InteractionHand, pos: BlockPos, blockId: String) = allowed("block.use") {
        val stack = player.getItemInHand(hand)
        it["player"] = PlayerWrap.wrap(player)
        it["hand"] = hand(hand)
        it["pos"] = pos(pos)
        it["block"] = LuaValue.valueOf(blockId)
        it["item"] = item(stack)
        it["itemId"] = LuaValue.valueOf(BuiltInRegistries.ITEM.getKey(stack.item).toString())
    }

    fun breakBlock(player: ServerPlayer, pos: BlockPos, blockId: String) = allowed("block.break") {
        it["player"] = PlayerWrap.wrap(player)
        it["pos"] = pos(pos)
        it["block"] = LuaValue.valueOf(blockId)
    }

    @JvmStatic
    fun placeBlock(player: ServerPlayer, pos: BlockPos, blockId: String) = allowed("block.place") {
        it["player"] = PlayerWrap.wrap(player)
        it["pos"] = pos(pos)
        it["block"] = LuaValue.valueOf(blockId)
    }

    // --- entities -------------------------------------------------------------------------------------------

    fun spawn(entity: Entity) = post("entity.spawn") { it["entity"] = EntityFactory.wrap(entity) }

    fun despawn(entity: Entity) = post("entity.despawn") { it["entity"] = EntityFactory.wrap(entity) }

    /**
     * `entity.hurt`: returns the damage to apply. Handlers may write `e.amount`; the value is read back after
     * dispatch. A cancelled event, or an amount of 0 or less (or NaN), returns 0 and the caller drops the hit.
     */
    @JvmStatic
    fun hurt(entity: LivingEntity, source: DamageSource, amount: Float): Float {
        val r = post("entity.hurt") {
            it.entity(entity)
            it["source"] = damageType(source)
            it["amount"] = LuaValue.valueOf(amount.toDouble())
            it["attacker"] = source.entity?.let(EntityFactory::wrap) ?: LuaValue.NIL
        }
        if (r.cancelled) return 0f
        val v = r.event?.rawget("amount") ?: return amount
        if (!v.isnumber()) return amount
        val a = v.todouble().toFloat()
        return if (a > 0f) a else 0f
    }

    fun damaged(entity: LivingEntity, source: DamageSource, amount: Float, blocked: Boolean) = post("entity.damaged") {
        it.entity(entity)
        it["source"] = damageType(source)
        it["amount"] = LuaValue.valueOf(amount.toDouble())
        it["attacker"] = source.entity?.let(EntityFactory::wrap) ?: LuaValue.NIL
        it["blocked"] = LuaValue.valueOf(blocked)
    }

    fun death(entity: LivingEntity, source: DamageSource, amount: Float) = allowed("entity.death") {
        it.entity(entity)
        it["source"] = damageType(source)
        it["amount"] = LuaValue.valueOf(amount.toDouble())
        it["attacker"] = source.entity?.let(EntityFactory::wrap) ?: LuaValue.NIL
    }

    /**
     * `entity.drops`: a death has run vanilla's loot step, [stacks] is what it would spawn (loot and mob equipment).
     * Handlers see them as the list `e.drops` and may remove, replace or append; `e.xp` starts at the vanilla amount.
     * Returns what finally drops, or null when a handler cancelled (no items, equipment or XP).
     */
    @JvmStatic
    fun drops(entity: LivingEntity, level: ServerLevel, source: DamageSource, stacks: List<ItemStack>): DeathDrops.Outcome<ItemStack>? {
        val vanilla = entity.getExperienceReward(level, source.entity)
        val r = post("entity.drops") {
            it.entity(entity)
            it["source"] = damageType(source)
            it["attacker"] = source.entity?.let(EntityFactory::wrap) ?: LuaValue.NIL
            it["xp"] = LuaValue.valueOf(vanilla.toDouble())
            it["drops"] = stacks.map(ItemStackWrap::wrap).toLuaArray()
        }
        return DeathDrops.outcome(r, vanilla, stacks, ItemStackWrap::unwrap) {
            ScriptErrors.error("entity.drops", "e.drops: expected a list of Items, skipped ${it.typename()} '${it.tojstring()}'")
        }
    }
}
