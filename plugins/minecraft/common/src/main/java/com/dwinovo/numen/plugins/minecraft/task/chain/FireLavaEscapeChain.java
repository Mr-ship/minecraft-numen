package com.dwinovo.numen.plugins.minecraft.task.chain;

import com.dwinovo.numen.api.config.ReflexConfig;
import com.dwinovo.numen.api.entity.Controls;
import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.entity.Stacks;
import com.dwinovo.numen.api.task.Activity;
import com.dwinovo.numen.api.task.BodyHold;
import com.dwinovo.numen.api.task.ReflexAccount;
import com.dwinovo.numen.api.task.Task;
import com.dwinovo.numen.api.task.TaskState;
import com.dwinovo.numen.api.task.reflex.Reflex;
import com.dwinovo.numen.plugins.minecraft.WorkProfile;
import com.dwinovo.numen.plugins.minecraft.act.Interaction;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions.FireLavaAction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 着火/岩浆自动脱离反射（order 15，紧跟高坠自救）：
 * <ul>
 *   <li>非蒸发维度且背包有水桶：向脚下倒水灭火或固化岩浆，脱险后在短窗口内收回水源；</li>
 *   <li>身处岩浆且无水桶（或在下界）：寻找最近安全干地朝岸边游跳脱出，或用非可燃实心方块垫脚抬升；</li>
 *   <li>受 {@link ReflexConfig.Snapshot#maxReflexHoldTicks()} 上限约束，脱险或到上限后释放身体并写事件通知大脑，原 Lua 任务自动恢复。</li>
 * </ul>
 */
public final class FireLavaEscapeChain implements Task, Reflex {

    public static final String ID = "fire_lava_escape";
    private static final int RECLAIM_TICKS = 20;
    private static final int SHORE_RADIUS = 6;

    private boolean active;
    private long heldSince = -1;
    private long cooldownUntil = Long.MIN_VALUE;
    private BlockPos placedWater;
    private int reclaimTicks;
    private String actionSummary = "escaped fire/lava";

    @Override
    public boolean canRun(NumenPlayer companion) {
        if (WorkProfile.of(companion).fearless()) {
            return false;
        }
        ReflexConfig.Snapshot cfg = ReflexConfig.current();
        long now = companion.level().getGameTime();
        if (active) {
            if (SafetyReflexDecisions.holdBudgetExceeded(now - heldSince, cfg)) {
                cooldownUntil = now + cfg.reflexCooldownTicks();
                finish(companion, "yielded back to owner task after reflex hold limit (" + actionSummary + ")");
                return false;
            }
            if (reclaiming(companion)) {
                return true;
            }
            FireLavaAction next = evaluate(companion, cfg);
            if (next != FireLavaAction.NONE) {
                return true;
            }
            finish(companion, actionSummary);
            return false;
        }
        if (SafetyReflexDecisions.inCooldown(now, cooldownUntil)) {
            return false;
        }
        return evaluate(companion, cfg) != FireLavaAction.NONE;
    }

    @Override
    public TaskState tick(NumenPlayer companion) {
        ReflexConfig.Snapshot cfg = ReflexConfig.current();
        if (!active) {
            active = true;
            heldSince = companion.level().getGameTime();
            actionSummary = "escaped fire/lava";
        }
        if (reclaiming(companion)) {
            if (--reclaimTicks <= 0) {
                placedWater = null;
                return TaskState.RUNNING;
            }
            reclaimWater(companion);
            return TaskState.RUNNING;
        }
        FireLavaAction action = evaluate(companion, cfg);
        companion.controls().releaseAll();
        switch (action) {
            case WATER_BUCKET -> extinguishWithWater(companion);
            case ESCAPE_SHORE -> swimToShore(companion);
            case PILLAR_BLOCK -> pillarOut(companion);
            case NONE -> { }
        }
        return TaskState.RUNNING;
    }

    private FireLavaAction evaluate(NumenPlayer companion, ReflexConfig.Snapshot cfg) {
        boolean inLava = companion.isInLava()
                || companion.level().getFluidState(companion.blockPosition()).is(FluidTags.LAVA);
        boolean onFire = companion.isOnFire();
        boolean fireRes = companion.hasEffect(MobEffects.FIRE_RESISTANCE);
        boolean waterEvap = companion.level().environmentAttributes().getValue(
                net.minecraft.world.attribute.EnvironmentAttributes.WATER_EVAPORATES, companion.blockPosition());
        boolean hasWater = companion.hotbar().count(Stacks.Which.of(Items.WATER_BUCKET)) > 0;
        boolean hasShore = inLava && findNearestDryShore(companion) != null;
        boolean hasBlock = findEscapeBlock(companion) != null;
        return SafetyReflexDecisions.chooseFireLavaAction(
                inLava, onFire, fireRes, hasWater, waterEvap, hasShore, hasBlock, cfg);
    }

    private void extinguishWithWater(NumenPlayer companion) {
        BlockPos below = companion.blockPosition().below();
        companion.look().at(Vec3.atCenterOf(below));
        BlockHitResult aim = companion.mouse().itemRayOn(ClipContext.Fluid.NONE, below);
        if (aim == null) {
            companion.setXRot(90.0f);
            aim = companion.mouse().itemRayOn(ClipContext.Fluid.NONE, companion.blockPosition());
        }
        companion.hotbar().grip(Stacks.Which.of(Items.WATER_BUCKET));
        Interaction.useInAir(companion, Interaction.Timing.once()).tick();
        if (aim != null) {
            placedWater = aim.getBlockPos().relative(aim.getDirection()).immutable();
            reclaimTicks = RECLAIM_TICKS;
        }
        actionSummary = "put out fire/lava with a water bucket";
    }

    private boolean reclaiming(NumenPlayer companion) {
        if (placedWater == null || reclaimTicks <= 0) {
            return false;
        }
        if (companion.isOnFire() || companion.isInLava()) {
            return false;
        }
        if (companion.hotbar().count(Stacks.Which.of(Items.BUCKET)) <= 0
                || companion.hotbar().count(Stacks.Which.of(Items.WATER_BUCKET)) > 0) {
            return false;
        }
        BlockState state = companion.level().getBlockState(placedWater);
        return state.getFluidState().getType() == Fluids.WATER && state.getFluidState().isSource();
    }

    private void reclaimWater(NumenPlayer companion) {
        companion.look().at(Vec3.atCenterOf(placedWater));
        BlockHitResult aim = companion.mouse().itemRayOn(ClipContext.Fluid.SOURCE_ONLY, placedWater);
        if (aim != null) {
            companion.hotbar().grip(Stacks.Which.of(Items.BUCKET));
            Interaction.useInAir(companion, Interaction.Timing.once()).tick();
            placedWater = null;
        }
    }

    private void swimToShore(NumenPlayer companion) {
        BlockPos shore = findNearestDryShore(companion);
        if (shore != null) {
            companion.look().faceToward(shore.getX() + 0.5, shore.getZ() + 0.5);
            companion.controls().press(Controls.Key.FORWARD);
            companion.controls().press(Controls.Key.SPRINT);
        }
        companion.controls().press(Controls.Key.JUMP);
        actionSummary = "escaped lava toward dry ground";
    }

    private void pillarOut(NumenPlayer companion) {
        Item block = findEscapeBlock(companion);
        companion.controls().press(Controls.Key.JUMP);
        if (block == null) {
            return;
        }
        BlockPos below = companion.blockPosition().below();
        companion.look().at(Vec3.atCenterOf(below));
        companion.hotbar().grip(Stacks.Which.of(block));
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(below), Direction.UP, below, false);
        Interaction.useBlock(companion, hit).tick();
        actionSummary = "pillared up out of lava with blocks";
    }

    private static BlockPos findNearestDryShore(NumenPlayer companion) {
        Level level = companion.level();
        BlockPos origin = companion.blockPosition();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -SHORE_RADIUS; dx <= SHORE_RADIUS; dx++) {
            for (int dz = -SHORE_RADIUS; dz <= SHORE_RADIUS; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    BlockPos feet = origin.offset(dx, dy, dz);
                    if (!level.isLoaded(feet)) {
                        continue;
                    }
                    BlockState ground = level.getBlockState(feet.below());
                    BlockState atFeet = level.getBlockState(feet);
                    BlockState head = level.getBlockState(feet.above());
                    if (!ground.isAir()
                            && ground.getFluidState().isEmpty()
                            && !ground.is(Blocks.MAGMA_BLOCK)
                            && atFeet.getFluidState().isEmpty()
                            && !atFeet.is(Blocks.FIRE)
                            && !atFeet.is(Blocks.SOUL_FIRE)
                            && atFeet.getCollisionShape(level, feet).isEmpty()
                            && head.getCollisionShape(level, feet.above()).isEmpty()) {
                        double d = feet.distSqr(origin);
                        if (d < bestDist) {
                            bestDist = d;
                            best = feet;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** 选一种非可燃、可垫脚的实心方块（圆石、深板岩、石头、泥土等）。 */
    static Item findEscapeBlock(NumenPlayer companion) {
        Inventory inv = companion.getInventory();
        for (int i = 0; i < inv.getNonEquipmentItems().size(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && isSafeSolidBlock(stack.getItem())) {
                return stack.getItem();
            }
        }
        return null;
    }

    static boolean isSafeSolidBlock(Item item) {
        return item == Items.COBBLESTONE
                || item == Items.COBBLED_DEEPSLATE
                || item == Items.STONE
                || item == Items.DEEPSLATE
                || item == Items.DIRT
                || item == Items.NETHERRACK
                || item == Items.BASALT
                || item == Items.BLACKSTONE
                || item == Items.ANDESITE
                || item == Items.DIORITE
                || item == Items.GRANITE
                || item == Items.TUFF
                || (item instanceof BlockItem bi && bi.getBlock().defaultBlockState().isSolid()
                        && !bi.getBlock().defaultBlockState().ignitedByLava());
    }

    private void finish(NumenPlayer companion, String summary) {
        BodyHold held = hold(companion);
        active = false;
        heldSince = -1;
        placedWater = null;
        reclaimTicks = 0;
        companion.controls().releaseAll();
        companion.mouse().releaseAll();
        if (held != null) {
            ReflexAccount.finished(companion, held, "shield",
                    Activity.of("numen_minecraft.reflex.fire_escaped", Math.round(companion.getHealth()),
                            Math.round(companion.getMaxHealth())),
                    "Your body " + summary + " on its own; resumed previous work.");
        }
    }

    @Override
    public BodyHold hold(NumenPlayer companion) {
        return !active ? null
                : new BodyHold(ID, "Your body is escaping fire or lava on its own.",
                        Activity.of("numen_minecraft.activity.fire_escape"), heldSince);
    }

    @Override
    public void stop(NumenPlayer companion, StopReason why) {
        if (why == StopReason.BODY_GONE && active) {
            finish(companion, "tried to escape fire/lava before dying");
        }
        companion.controls().releaseAll();
        companion.mouse().releaseAll();
    }

    @Override
    public String name() {
        return ID;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String describe() {
        return "when on fire or in lava, your body automatically extinguishes with a water bucket or escapes to dry ground/blocks and reports afterwards";
    }
}
