package ru.pyxiion.ignis.paperhook;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * ASM transformer for the combat/entity hooks. Target classes must match the pinned Paper build.
 *
 * <p>Injected code calls {@code ru.pyxiion.ignis.paperhook.HookBridge.dispatch(String, Object[])} (bootstrap-visible).
 * HookBridge must never throw. Contracts (args are Objects, primitives boxed):
 * <ul>
 *   <li>{@code entity.hurt} [entity, level, source, Float amount] at LivingEntity.hurtServer head. Boolean.FALSE or a
 *       Number amount &le; 0 (incl. NaN) returns false without running vanilla. Number &gt; 0 replaces the amount.
 *       Null/other proceeds with the original amount.</li>
 *   <li>{@code entity.death} [entity, level, source, Float amount] at the isDeadOrDying check guarding die() inside
 *       LivingEntity.hurtServer (after damage, before totem). Boolean.FALSE skips die() for this hit (falls through to
 *       the hurt-sound branch). Other returns are ignored.</li>
 *   <li>{@code entity.damaged} [entity, source, Float amount, Boolean blocked] just before the final return of
 *       LivingEntity.hurtServer, skipped when isDeadOrDying. Non-cancellable; the return value is discarded.</li>
 *   <li>{@code player.kill} [killer, victim, source]; killer is always a ServerPlayer. Fires after Entity.killedEntity
 *       returns in LivingEntity.die, or from Entity.awardKillScore when both killer and victim are ServerPlayers
 *       (ServerPlayer.die never reaches the killedEntity site). Non-cancellable; return discarded.</li>
 *   <li>{@code entity.drops} [victim, level, source, List drops] inside CraftEventFactory death-event calls, after
 *       Bukkit has set expToDrop from the (uncancelled) Bukkit death event. Boolean.FALSE clears the live drops list
 *       and sets expToDrop to 0. A Number sets expToDrop to max(0, intValue) and leaves the list alone. The list is
 *       live: in-place mutation by the callback takes effect. Non-player path only when delayedDrops is true.</li>
 * </ul>
 */
public final class AgentEntityTransformer {

    private static final String LIVING_ENTITY = "net/minecraft/world/entity/LivingEntity";
    private static final String ENTITY = "net/minecraft/world/entity/Entity";
    private static final String SERVER_PLAYER = "net/minecraft/server/level/ServerPlayer";
    private static final String DAMAGE_SOURCE = "net/minecraft/world/damagesource/DamageSource";
    private static final String CRAFT_EVENT_FACTORY = "org/bukkit/craftbukkit/event/CraftEventFactory";
    private static final String HOOK_BRIDGE = "ru/pyxiion/ignis/paperhook/HookBridge";
    private static final String DISPATCH_DESC = "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";

    private static final String HURT_DESC =
            "(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z";
    private static final String DIE_DESC = "(Lnet/minecraft/world/damagesource/DamageSource;)V";
    private static final String KILLED_ENTITY_DESC =
            "(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;"
                    + "Lnet/minecraft/world/damagesource/DamageSource;)Z";
    private static final String AWARD_KILL_SCORE_DESC =
            "(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;)V";
    private static final String CALL_ENTITY_DEATH_DESC =
            "(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;"
                    + "Lnet/minecraft/world/damagesource/DamageSource;Ljava/util/List;Z)"
                    + "Lorg/bukkit/event/entity/EntityDeathEvent;";
    private static final String CALL_PLAYER_DEATH_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/damagesource/DamageSource;Ljava/util/List;"
                    + "Lnet/kyori/adventure/text/Component;ZZ)Lorg/bukkit/event/entity/PlayerDeathEvent;";

    private AgentEntityTransformer() {}

    public static byte[] transform(String internalClassName, byte[] bytes) {
        if (internalClassName == null || bytes == null) return null;
        boolean living = LIVING_ENTITY.equals(internalClassName);
        boolean entity = ENTITY.equals(internalClassName);
        boolean craftFactory = CRAFT_EVENT_FACTORY.equals(internalClassName);
        if (!living && !entity && !craftFactory) return null;
        try {
            ClassNode node = new ClassNode(Opcodes.ASM9);
            new ClassReader(bytes).accept(node, 0);
            boolean applied = false;
            if (living) applied |= hookLivingEntity(node);
            if (entity) applied |= hookEntity(node);
            if (craftFactory) applied |= hookCraftEventFactory(node);
            if (!applied) throw new IllegalStateException("Missing entity hooks in " + internalClassName);
            ClassWriter writer = new HookClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            return writer.toByteArray();
        } catch (RuntimeException e) {
            throw e;
        }
    }

    private static boolean require(boolean matched, String hook) {
        if (!matched) throw new IllegalStateException("Missing " + hook);
        return true;
    }

    // --- LivingEntity: entity.hurt / entity.death / entity.damaged in hurtServer, player.kill in die --------------

    private static boolean hookLivingEntity(ClassNode node) {
        boolean applied = false;
        MethodNode hurt = findMethod(node, "hurtServer", HURT_DESC);
        if (hurt == null) throw new IllegalStateException("Missing hurtServer");
        if (hurt != null) {
            int scratch = hurt.maxLocals;
            // Order matters: later finders scan for patterns the earlier hooks would otherwise shadow.
            applied |= require(hookDeath(hurt, scratch + 1), "entity.death");
            applied |= require(hookDamaged(hurt), "entity.damaged");
            applied |= require(hookHurt(hurt, scratch), "entity.hurt");
        }
        MethodNode die = findMethod(node, "die", DIE_DESC);
        if (die == null) throw new IllegalStateException("Missing die");
        applied |= require(hookPlayerKillInDie(die), "player.kill");
        return applied;
    }

    private static boolean hookHurt(MethodNode m, int scratch) {
        int levelSlot = argSlot(m.desc, 0, false);
        int sourceSlot = argSlot(m.desc, 1, false);
        int amountSlot = argSlot(m.desc, 2, false);
        LabelNode cancel = new LabelNode();
        LabelNode notFalse = new LabelNode();
        LabelNode notNumber = new LabelNode();

        InsnList code = dispatch("entity.hurt",
                aload(0), aload(levelSlot), aload(sourceSlot), boxFloat(amountSlot));
        code.add(new VarInsnNode(Opcodes.ASTORE, scratch));
        addJumpIfFalse(code, scratch, cancel, notFalse);
        code.add(notFalse);
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, "java/lang/Number"));
        code.add(new JumpInsnNode(Opcodes.IFEQ, notNumber));
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "floatValue", "()F", false));
        code.add(new VarInsnNode(Opcodes.FSTORE, amountSlot));
        // FCMPL (not FCMPG): NaN compares as less-than, so NaN and <= 0 both drop the hit, as in GameEvents.hurt.
        code.add(new VarInsnNode(Opcodes.FLOAD, amountSlot));
        code.add(new InsnNode(Opcodes.FCONST_0));
        code.add(new InsnNode(Opcodes.FCMPL));
        code.add(new JumpInsnNode(Opcodes.IFLE, cancel));
        code.add(notNumber);
        m.instructions.insert(code);

        InsnList cancelBlock = new InsnList();
        cancelBlock.add(cancel);
        cancelBlock.add(new InsnNode(Opcodes.ICONST_0));
        cancelBlock.add(new InsnNode(Opcodes.IRETURN));
        m.instructions.add(cancelBlock);
        return true;
    }

    private static boolean hookDeath(MethodNode m, int scratch) {
        MethodInsnNode check = null;
        int found = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (insn instanceof MethodInsnNode mi
                    && mi.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && LIVING_ENTITY.equals(mi.owner)
                    && "isDeadOrDying".equals(mi.name)
                    && "()Z".equals(mi.desc)) {
                check = mi;
                found++;
            }
        }
        if (found != 1 || check == null) return false;
        AbstractInsnNode next = nextReal(check);
        if (!(next instanceof JumpInsnNode jump) || jump.getOpcode() != Opcodes.IFEQ) return false;
        LabelNode elseLabel = jump.label;
        // The check is fed by an aload of this; insert before that load so the stack is empty at the insertion point
        // (the cancel jump must reach the else branch with an empty stack, like the original ifeq).
        AbstractInsnNode feed = previousReal(check);
        if (!(feed instanceof VarInsnNode load) || load.getOpcode() != Opcodes.ALOAD) return false;

        int levelSlot = argSlot(m.desc, 0, false);
        int sourceSlot = argSlot(m.desc, 1, false);
        int amountSlot = argSlot(m.desc, 2, false);
        LabelNode after = new LabelNode();

        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, LIVING_ENTITY, "isDeadOrDying", "()Z", false));
        code.add(new JumpInsnNode(Opcodes.IFEQ, after));
        InsnList call = dispatch("entity.death",
                aload(0), aload(levelSlot), aload(sourceSlot), boxFloat(amountSlot));
        code.add(call);
        code.add(new VarInsnNode(Opcodes.ASTORE, scratch));
        addJumpIfFalse(code, scratch, elseLabel, after);
        code.add(after);
        m.instructions.insertBefore(feed, code);
        return true;
    }

    private static boolean hookDamaged(MethodNode m) {
        int blockedSlot = findBlockedSlot(m);
        if (blockedSlot < 0) return false;
        AbstractInsnNode[] insns = m.instructions.toArray();
        AbstractInsnNode loadResult = null;
        for (int i = insns.length - 1; i >= 0; i--) {
            if (insns[i].getOpcode() == Opcodes.IRETURN) {
                AbstractInsnNode prev = previousReal(insns[i]);
                if (prev instanceof VarInsnNode var && var.getOpcode() == Opcodes.ILOAD) loadResult = prev;
                break;
            }
        }
        if (loadResult == null) return false;

        int sourceSlot = argSlot(m.desc, 1, false);
        int amountSlot = argSlot(m.desc, 2, false);
        LabelNode skip = new LabelNode();

        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, LIVING_ENTITY, "isDeadOrDying", "()Z", false));
        code.add(new JumpInsnNode(Opcodes.IFNE, skip));
        code.add(dispatch("entity.damaged",
                aload(0), aload(sourceSlot), boxFloat(amountSlot), boxBoolean(blockedSlot)));
        code.add(new InsnNode(Opcodes.POP));
        code.add(skip);
        m.instructions.insertBefore(loadResult, code);
        return true;
    }

    /** The blocked flag in this build: fload 6 (damageBlocked) compared above 0, then stored as a boolean local. */
    private static int findBlockedSlot(MethodNode m) {
        AbstractInsnNode[] insns = m.instructions.toArray();
        for (int i = 0; i < insns.length; i++) {
            if (!(insns[i] instanceof VarInsnNode fload) || fload.getOpcode() != Opcodes.FLOAD || fload.var != 6) {
                continue;
            }
            int j = nextIndex(insns, i + 1);
            if (j >= insns.length || insns[j].getOpcode() != Opcodes.FCONST_0) continue;
            j = nextIndex(insns, j + 1);
            if (j >= insns.length || insns[j].getOpcode() != Opcodes.FCMPL) continue;
            j = nextIndex(insns, j + 1);
            if (j >= insns.length || !(insns[j] instanceof JumpInsnNode jump)
                    || jump.getOpcode() != Opcodes.IFLE) continue;
            j = nextIndex(insns, j + 1);
            if (j >= insns.length || insns[j].getOpcode() != Opcodes.ICONST_1) continue;
            j = nextIndex(insns, j + 1);
            if (j >= insns.length || !(insns[j] instanceof JumpInsnNode gotoInsn)
                    || gotoInsn.getOpcode() != Opcodes.GOTO) continue;
            j = nextIndex(insns, j + 1);
            if (j >= insns.length || insns[j].getOpcode() != Opcodes.ICONST_0) continue;
            j = nextIndex(insns, j + 1);
            if (j < insns.length && insns[j] instanceof VarInsnNode store
                    && store.getOpcode() == Opcodes.ISTORE) {
                return store.var;
            }
            return -1;
        }
        return -1;
    }

    private static boolean hookPlayerKillInDie(MethodNode die) {
        MethodInsnNode killed = null;
        int found = 0;
        for (AbstractInsnNode insn : die.instructions.toArray()) {
            if (insn instanceof MethodInsnNode mi
                    && mi.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && ENTITY.equals(mi.owner)
                    && "killedEntity".equals(mi.name)
                    && KILLED_ENTITY_DESC.equals(mi.desc)) {
                killed = mi;
                found++;
            }
        }
        if (found != 1 || killed == null) return false;
        int killerSlot = findSourceEntitySlot(die);
        if (killerSlot < 0) return false;
        int sourceSlot = argSlot(die.desc, 0, false);
        LabelNode skip = new LabelNode();

        // The killedEntity result stays on the stack underneath; every added sequence is balanced above it.
        InsnList code = new InsnList();
        code.add(aload(killerSlot));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, SERVER_PLAYER));
        code.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        code.add(dispatch("player.kill", aload(killerSlot), aload(0), aload(sourceSlot)));
        code.add(new InsnNode(Opcodes.POP));
        code.add(skip);
        die.instructions.insert(killed, code);
        return true;
    }

    /** source.getEntity() stored into a local at the top of LivingEntity.die. */
    private static int findSourceEntitySlot(MethodNode die) {
        AbstractInsnNode[] insns = die.instructions.toArray();
        for (int i = 0; i < insns.length; i++) {
            if (insns[i] instanceof MethodInsnNode mi
                    && mi.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && DAMAGE_SOURCE.equals(mi.owner)
                    && "getEntity".equals(mi.name)
                    && "()Lnet/minecraft/world/entity/Entity;".equals(mi.desc)) {
                int j = nextIndex(insns, i + 1);
                if (j < insns.length && insns[j] instanceof VarInsnNode store
                        && store.getOpcode() == Opcodes.ASTORE) {
                    return store.var;
                }
                return -1;
            }
        }
        return -1;
    }

    // --- Entity.awardKillScore: player.kill for player victims ---------------------------------------------------

    private static boolean hookEntity(ClassNode node) {
        MethodNode m = findMethod(node, "awardKillScore", AWARD_KILL_SCORE_DESC);
        if (m == null) return false;
        LabelNode done = new LabelNode();
        InsnList code = new InsnList();
        // this = killer, arg1 = victim, arg2 = source. The mob-victim case is covered in LivingEntity.die.
        code.add(aload(0));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, SERVER_PLAYER));
        code.add(new JumpInsnNode(Opcodes.IFEQ, done));
        code.add(aload(1));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, SERVER_PLAYER));
        code.add(new JumpInsnNode(Opcodes.IFEQ, done));
        code.add(dispatch("player.kill", aload(0), aload(1), aload(2)));
        code.add(new InsnNode(Opcodes.POP));
        code.add(done);
        m.instructions.insert(code);
        return true;
    }

    // --- CraftEventFactory: entity.drops after expToDrop is assigned ---------------------------------------------

    private static boolean hookCraftEventFactory(ClassNode node) {
        boolean applied = false;
        MethodNode entityDeath = findMethod(node, "callEntityDeathEvent", CALL_ENTITY_DEATH_DESC);
        if (entityDeath == null) throw new IllegalStateException("Missing entity death drops");
        applied |= require(hookDrops(entityDeath, 1, 0, 2, 3, 4), "entity.drops");
        MethodNode playerDeath = findMethod(node, "callPlayerDeathEvent", CALL_PLAYER_DEATH_DESC);
        if (playerDeath == null) throw new IllegalStateException("Missing player death drops");
        applied |= require(hookDrops(playerDeath, 0, -1, 1, 2, -1), "player drops");
        return applied;
    }

    /** levelSlot and delayedSlot are -1 when absent (level is then victim.level(); no delayed guard). */
    private static boolean hookDrops(MethodNode m, int victimSlot, int levelSlot, int sourceSlot, int dropsSlot,
            int delayedSlot) {
        FieldInsnNode assign = null;
        int found = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (insn instanceof FieldInsnNode fi
                    && fi.getOpcode() == Opcodes.PUTFIELD
                    && "expToDrop".equals(fi.name)
                    && "I".equals(fi.desc)) {
                assign = fi;
                found++;
            }
        }
        if (found != 1 || assign == null) return false;

        int scratch = m.maxLocals;
        LabelNode done = new LabelNode();
        LabelNode notFalse = new LabelNode();
        InsnList code = new InsnList();
        if (delayedSlot >= 0) {
            code.add(new VarInsnNode(Opcodes.ILOAD, delayedSlot));
            code.add(new JumpInsnNode(Opcodes.IFEQ, done));
        }
        InsnList levelArg = levelSlot >= 0
                ? aload(levelSlot)
                : levelCall(victimSlot);
        code.add(dispatch("entity.drops",
                aload(victimSlot), levelArg, aload(sourceSlot), aload(dropsSlot)));
        code.add(new VarInsnNode(Opcodes.ASTORE, scratch));
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, "java/lang/Boolean"));
        code.add(new JumpInsnNode(Opcodes.IFEQ, notFalse));
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Boolean"));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false));
        code.add(new JumpInsnNode(Opcodes.IFNE, notFalse));
        code.add(aload(dropsSlot));
        code.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/List", "clear", "()V", true));
        code.add(aload(victimSlot));
        code.add(new InsnNode(Opcodes.ICONST_0));
        code.add(new FieldInsnNode(Opcodes.PUTFIELD, LIVING_ENTITY, "expToDrop", "I"));
        code.add(new JumpInsnNode(Opcodes.GOTO, done));
        code.add(notFalse);
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, "java/lang/Number"));
        code.add(new JumpInsnNode(Opcodes.IFEQ, done));
        code.add(aload(victimSlot));
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "intValue", "()I", false));
        code.add(new InsnNode(Opcodes.ICONST_0));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "max", "(II)I", false));
        code.add(new FieldInsnNode(Opcodes.PUTFIELD, LIVING_ENTITY, "expToDrop", "I"));
        code.add(done);
        m.instructions.insert(assign, code);
        return true;
    }

    private static InsnList levelCall(int victimSlot) {
        InsnList level = aload(victimSlot);
        level.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, ENTITY, "level",
                "()Lnet/minecraft/world/level/Level;", false));
        return level;
    }

    // --- building blocks -----------------------------------------------------------------------------------------

    /** If the scratch value is Boolean.FALSE jump to {@code target}, else to {@code notFalse} (added by caller). */
    private static void addJumpIfFalse(InsnList code, int scratch, LabelNode target, LabelNode notFalse) {
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, "java/lang/Boolean"));
        code.add(new JumpInsnNode(Opcodes.IFEQ, notFalse));
        code.add(aload(scratch));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Boolean"));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false));
        code.add(new JumpInsnNode(Opcodes.IFNE, notFalse));
        code.add(new JumpInsnNode(Opcodes.GOTO, target));
    }

    private static InsnList dispatch(String hook, InsnList... args) {
        InsnList code = new InsnList();
        code.add(dispatchHead(hook, args.length));
        for (int i = 0; i < args.length; i++) {
            code.add(new InsnNode(Opcodes.DUP));
            pushInt(code, i);
            code.add(args[i]);
            code.add(new InsnNode(Opcodes.AASTORE));
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK_BRIDGE, "dispatch", DISPATCH_DESC, false));
        return code;
    }

    private static InsnList dispatchHead(String hook, int length) {
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(hook));
        pushInt(code, length);
        code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        return code;
    }

    private static void pushInt(InsnList code, int value) {
        if (value >= 0 && value <= 5) {
            code.add(new InsnNode(Opcodes.ICONST_0 + value));
        } else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            code.add(new IntInsnNode(Opcodes.BIPUSH, value));
        } else {
            code.add(new IntInsnNode(Opcodes.SIPUSH, value));
        }
    }

    private static InsnList aload(int slot) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ALOAD, slot));
        return code;
    }

    private static InsnList boxFloat(int slot) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.FLOAD, slot));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Float", "valueOf",
                "(F)Ljava/lang/Float;", false));
        return code;
    }

    private static InsnList boxBoolean(int slot) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ILOAD, slot));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf",
                "(Z)Ljava/lang/Boolean;", false));
        return code;
    }

    private static int argSlot(String desc, int argIndex, boolean isStatic) {
        Type[] args = Type.getMethodType(desc).getArgumentTypes();
        int slot = isStatic ? 0 : 1;
        for (int i = 0; i < argIndex; i++) slot += args[i].getSize();
        return slot;
    }

    private static MethodNode findMethod(ClassNode node, String name, String desc) {
        for (MethodNode m : node.methods) {
            if (name.equals(m.name) && desc.equals(m.desc)) return m;
        }
        return null;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode insn) {
        AbstractInsnNode next = insn.getNext();
        while (next != null && (next instanceof LabelNode
                || next instanceof LineNumberNode
                || next instanceof FrameNode)) {
            next = next.getNext();
        }
        return next;
    }

    private static AbstractInsnNode previousReal(AbstractInsnNode insn) {
        AbstractInsnNode prev = insn.getPrevious();
        while (prev != null && (prev instanceof LabelNode
                || prev instanceof LineNumberNode
                || prev instanceof FrameNode)) {
            prev = prev.getPrevious();
        }
        return prev;
    }

    private static int nextIndex(AbstractInsnNode[] insns, int from) {
        int i = from;
        while (i < insns.length && (insns[i] instanceof LabelNode
                || insns[i] instanceof LineNumberNode
                || insns[i] instanceof FrameNode)) {
            i++;
        }
        return i;
    }
}
