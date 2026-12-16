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
import com.dwinovo.numen.plugins.minecraft.combat.Danger;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions.VitalAction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

/**
 * 低血量安全保命反射（order 25，排在换气之后、普通战斗之前）：
 * <ul>
 *   <li>血量低于阈值（默认半血）且背包有安全食物：自动吃东西回血；</li>
 *   <li>低血量且附近有敌对生物：有盾时举盾并向墙边/背离威胁方向后退，危急或无盾时朝威胁方向放置掩体方块封墙；</li>
 *   <li>触发时经 {@code CompanionBrain} 自动暂停当前 Lua/后台任务；脱险、吃完或达到 {@code maxReflexHoldTicks} 时释放身体并恢复原任务，
 *       事后经 {@link ReflexAccount#finished} 写入事件队列通知大脑发生了什么。</li>
 * </ul>
 */
public final class VitalSurvivalChain implements Task, Reflex {

    public static final String ID = "vital_survival";

    private static final int SHIELD_HOLD_TICKS = 30;
    private static final int WALL_COOLDOWN_TICKS = 60;
    private static final int HEAL_ITEM_RETRY_TICKS = 40;
    private static final ResourceLocation MAGIC_POTION_ID = new ResourceLocation("fight_more", "magic_potion");

    private boolean active;
    private long heldSince = -1;
    private long cooldownUntil = Long.MIN_VALUE;
    private long lastWallTick = Long.MIN_VALUE;
    private long lastHealItemTick = Long.MIN_VALUE;
    private Interaction eating;
    private Interaction shielding;
    private int shieldTicksLeft;
    private boolean ateFood;
    private boolean usedHealItem;
    private boolean raisedShield;
    private boolean placedWall;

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
                finish(companion, true);
                return false;
            }
            if (eating != null || (shielding != null && shieldTicksLeft > 0)) {
                return true;
            }
            VitalAction next = evaluate(companion, cfg, now);
            if (next != VitalAction.NONE) {
                return true;
            }
            finish(companion, false);
            return false;
        }
        if (SafetyReflexDecisions.inCooldown(now, cooldownUntil)) {
            return false;
        }
        return evaluate(companion, cfg, now) != VitalAction.NONE;
    }

    @Override
    public TaskState tick(NumenPlayer companion) {
        ReflexConfig.Snapshot cfg = ReflexConfig.current();
        long now = companion.level().getGameTime();
        if (!active) {
            active = true;
            heldSince = now;
            ateFood = false;
            usedHealItem = false;
            raisedShield = false;
            placedWall = false;
        }

        // 正在吃东西：吃到底或失败收尾
        if (eating != null) {
            Interaction.Status st = eating.tick();
            if (st == Interaction.Status.DONE) {
                ateFood = true;
                eating = null;
            } else if (st == Interaction.Status.FAILED) {
                eating = null;
            }
            return TaskState.RUNNING;
        }

        // 正在举盾后退：保持面向最近威胁，向墙边/远离威胁方向后退
        if (shielding != null) {
            List<Mob> threats = nearbyHostiles(companion, cfg);
            if (threats.isEmpty() || --shieldTicksLeft <= 0) {
                shielding.stop();
                shielding = null;
                companion.controls().releaseAll();
                return TaskState.RUNNING;
            }
            Mob nearest = threats.get(0);
            retreatWithShield(companion, nearest);
            shielding.tick();
            return TaskState.RUNNING;
        }

        if (cfg.enableVitalSurvival()
                && SafetyReflexDecisions.isLowHealth(companion.getHealth(), companion.getMaxHealth(), cfg)) {
            Item instantHeal = findReadyInstantHealItem(companion, now);
            if (instantHeal != null) {
                useInstantHealItem(companion, instantHeal, now);
                return TaskState.RUNNING;
            }
        }

        VitalAction action = evaluate(companion, cfg, now);
        companion.controls().releaseAll();
        switch (action) {
            case EMERGENCY_WALL -> placeEmergencyWall(companion, cfg, now);
            case SHIELD_RETREAT -> startShieldRetreat(companion, cfg);
            case EAT -> startEating(companion);
            case NONE -> { }
        }
        return TaskState.RUNNING;
    }

    private VitalAction evaluate(NumenPlayer companion, ReflexConfig.Snapshot cfg, long now) {
        List<Mob> hostiles = nearbyHostiles(companion, cfg);
        boolean hasHostiles = !hostiles.isEmpty();
        boolean canEatNow = findBestFood(companion) != null;
        boolean hasInstantHeal = findReadyInstantHealItem(companion, now) != null;
        boolean canHealNow = canEatNow || hasInstantHeal;
        boolean nearestHoldsAxe = hasHostiles && hostiles.get(0).getMainHandItem().getItem() instanceof AxeItem;
        // 面对卫道士/猪灵蛮兵等持斧怪时不干站举盾吃 5 秒破盾
        boolean hasShield = carriesShield(companion) && !SafetyReflexDecisions.isShieldRiskyAgainstAttacker(nearestHoldsAxe);
        boolean canPlaceWall = hasHostiles && FireLavaEscapeChain.findEscapeBlock(companion) != null;
        boolean wallRecently = (now - lastWallTick) < WALL_COOLDOWN_TICKS;
        VitalAction vital = SafetyReflexDecisions.chooseVitalAction(
                companion.getHealth(), companion.getMaxHealth(),
                hasHostiles, canHealNow, hasShield, canPlaceWall, wallRecently, cfg);
        if (vital != VitalAction.NONE) {
            return vital;
        }
        int foodLevel = companion.getFoodData().getFoodLevel();
        if (SafetyReflexDecisions.shouldAutoEatForHunger(
                companion.getHealth(), companion.getMaxHealth(), foodLevel, hasHostiles, canEatNow, cfg)) {
            return VitalAction.EAT;
        }
        return VitalAction.NONE;
    }

    private static List<Mob> nearbyHostiles(NumenPlayer companion, ReflexConfig.Snapshot cfg) {
        List<Mob> mobs = Danger.hostilesAndLastAttacker(companion, cfg.lowHealthHostileRadius());
        mobs.sort(Comparator.comparingDouble(companion::distanceToSqr));
        return mobs;
    }

    private void startEating(NumenPlayer companion) {
        Item food = findBestFood(companion);
        if (food == null) {
            return;
        }
        companion.controls().stop();
        companion.hotbar().grip(Stacks.Which.of(food));
        eating = Interaction.useInAir(companion, Interaction.Timing.hold());
        eating.tick();
    }

    private void startShieldRetreat(NumenPlayer companion, ReflexConfig.Snapshot cfg) {
        List<Mob> threats = nearbyHostiles(companion, cfg);
        if (threats.isEmpty()) {
            return;
        }
        if (companion.getOffhandItem().is(Items.SHIELD)) {
            // 副手已有盾：主手若空或无需先换，直接按右键举盾；若主手有会抢右键的东西，优先换出盾到主手保证稳定举盾
            if (!companion.getMainHandItem().isEmpty() && !companion.getMainHandItem().is(Items.SHIELD)) {
                companion.hotbar().grip(Stacks.Which.of(Items.SHIELD));
            }
        } else {
            companion.hotbar().grip(Stacks.Which.of(Items.SHIELD));
        }
        shieldTicksLeft = SHIELD_HOLD_TICKS;
        raisedShield = true;
        retreatWithShield(companion, threats.get(0));
        shielding = Interaction.useInAir(companion, Interaction.Timing.hold(SHIELD_HOLD_TICKS));
        shielding.tick();
    }

    /** 面向威胁举盾并向墙边/远离威胁方向后退，避免背身吃箭。 */
    private static void retreatWithShield(NumenPlayer companion, Mob threat) {
        companion.look().at(threat.getEyePosition());
        companion.controls().releaseAll();
        // 已经背靠实心墙体时原地蹲稳举盾，不再乱撞
        if (!hasSolidCoverBehind(companion, threat)) {
            companion.controls().press(Controls.Key.BACK);
        }
        companion.controls().press(Controls.Key.SNEAK);
    }

    private static boolean hasSolidCoverBehind(NumenPlayer companion, Mob threat) {
        double dx = companion.getX() - threat.getX();
        double dz = companion.getZ() - threat.getZ();
        Direction back = Math.abs(dx) >= Math.abs(dz)
                ? (dx >= 0 ? Direction.EAST : Direction.WEST)
                : (dz >= 0 ? Direction.SOUTH : Direction.NORTH);
        BlockPos behindFeet = companion.blockPosition().relative(back);
        Level level = companion.level();
        return !level.getBlockState(behindFeet).getCollisionShape(level, behindFeet).isEmpty()
                || !level.getBlockState(behindFeet.above()).getCollisionShape(level, behindFeet.above()).isEmpty();
    }

    /** 在面向最近敌怪的 1 格前沿尝试放置 1~2 格高度掩体墙阻断追击或箭矢。 */
    private void placeEmergencyWall(NumenPlayer companion, ReflexConfig.Snapshot cfg, long now) {
        List<Mob> threats = nearbyHostiles(companion, cfg);
        Item block = FireLavaEscapeChain.findEscapeBlock(companion);
        if (threats.isEmpty() || block == null) {
            lastWallTick = now;
            return;
        }
        Mob threat = threats.get(0);
        double dx = threat.getX() - companion.getX();
        double dz = threat.getZ() - companion.getZ();
        Direction toward = Math.abs(dx) >= Math.abs(dz)
                ? (dx >= 0 ? Direction.EAST : Direction.WEST)
                : (dz >= 0 ? Direction.SOUTH : Direction.NORTH);
        BlockPos base = companion.blockPosition().relative(toward);
        Level level = companion.level();
        companion.hotbar().grip(Stacks.Which.of(block));

        boolean anyPlaced = false;
        // 先尝试放脚部一格（依附下方实心格），再尝试放眼部一格（依附刚放的脚部格）挡骷髅箭
        if (level.getBlockState(base).canBeReplaced() && !level.getBlockState(base.below()).isAir()) {
            BlockPos anchor = base.below();
            companion.look().at(Vec3.atCenterOf(anchor));
            Interaction.useBlock(companion, new BlockHitResult(Vec3.atCenterOf(anchor), Direction.UP, anchor, false)).tick();
            anyPlaced = true;
        }
        BlockPos upper = base.above();
        if (level.getBlockState(upper).canBeReplaced() && !level.getBlockState(base).isAir()) {
            companion.look().at(Vec3.atCenterOf(base));
            Interaction.useBlock(companion, new BlockHitResult(Vec3.atCenterOf(base), Direction.UP, base, false)).tick();
            anyPlaced = true;
        }
        if (anyPlaced) {
            placedWall = true;
        }
        lastWallTick = now;
    }

    private static boolean carriesShield(NumenPlayer companion) {
        return companion.getOffhandItem().is(Items.SHIELD)
                || companion.hotbar().count(Stacks.Which.of(Items.SHIELD)) > 0;
    }

    /**
     * 选择背包中当前能吃的最佳安全食物（按营养+饱和度优先，跳过腐肉/生鸡/河豚/毒马铃薯/蜘蛛眼）。
     * 饱食度已满时仅允许吃金苹果等 {@code canAlwaysEat} 的保命食物。
     */
    private static Item findBestFood(NumenPlayer companion) {
        if (!WorkProfile.of(companion).hasHunger()) {
            return null;
        }
        boolean hungry = companion.getFoodData().needsFood();
        Inventory inv = companion.getInventory();
        Item best = null;
        float bestScore = -1f;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty() || isUnsafeFood(stack.getItem())) {
                continue;
            }
            FoodProperties food = stack.getItem().getFoodProperties();
            if (food == null) {
                continue;
            }
            if (!hungry && !food.canAlwaysEat()) {
                continue;
            }
            float score = food.getNutrition() + food.getSaturationModifier() * food.getNutrition() * 2f;
            if (stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE)) {
                score += 20f;
            }
            if (score > bestScore) {
                bestScore = score;
                best = stack.getItem();
            }
        }
        return best;
    }

    /** 零硬依赖识别兼容模组的瞬发治疗道具（例如《沉浸战斗》疗愈师专属无限药水 {@code fight_more:magic_potion}）。 */
    public static boolean isInstantHealModItem(ResourceLocation itemId) {
        return MAGIC_POTION_ID.equals(itemId);
    }

    private Item findReadyInstantHealItem(NumenPlayer companion, long now) {
        if ((now - lastHealItemTick) < HEAL_ITEM_RETRY_TICKS) {
            return null;
        }
        Item main = checkReadyInstantHeal(companion, companion.getMainHandItem());
        if (main != null) {
            return main;
        }
        Item off = checkReadyInstantHeal(companion, companion.getOffhandItem());
        if (off != null) {
            return off;
        }
        Inventory inv = companion.getInventory();
        for (int i = 0; i < inv.items.size(); i++) {
            Item found = checkReadyInstantHeal(companion, inv.getItem(i));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static Item checkReadyInstantHeal(NumenPlayer companion, ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        Item item = stack.getItem();
        if (!isInstantHealModItem(BuiltInRegistries.ITEM.getKey(item))) {
            return null;
        }
        return companion.getCooldowns().isOnCooldown(item) ? null : item;
    }

    private void useInstantHealItem(NumenPlayer companion, Item item, long now) {
        float beforeHp = companion.getHealth();
        companion.hotbar().grip(Stacks.Which.of(item));
        Interaction.useInAir(companion, Interaction.Timing.once()).tick();
        lastHealItemTick = now;
        if (companion.getHealth() > beforeHp + 0.1f || companion.getCooldowns().isOnCooldown(item)) {
            usedHealItem = true;
        }
    }

    private static boolean isUnsafeFood(Item item) {
        return item == Items.ROTTEN_FLESH
                || item == Items.SPIDER_EYE
                || item == Items.PUFFERFISH
                || item == Items.POISONOUS_POTATO
                || item == Items.CHICKEN;
    }

    private void finish(NumenPlayer companion, boolean hitBudget) {
        BodyHold held = hold(companion);
        active = false;
        heldSince = -1;
        if (eating != null) {
            eating.stop();
            eating = null;
        }
        if (shielding != null) {
            shielding.stop();
            shielding = null;
        }
        shieldTicksLeft = 0;
        companion.controls().releaseAll();
        companion.mouse().releaseAll();
        if (held == null) {
            return;
        }
        StringBuilder actions = new StringBuilder();
        if (placedWall) actions.append("placed emergency cover wall");
        if (raisedShield) {
            if (!actions.isEmpty()) actions.append(", ");
            actions.append("raised shield and backed to cover");
        }
        if (usedHealItem) {
            if (!actions.isEmpty()) actions.append(", ");
            actions.append("used instant healing potion");
        }
        if (ateFood) {
            if (!actions.isEmpty()) actions.append(", ");
            actions.append("ate food");
        }
        if (actions.isEmpty()) {
            actions.append("took emergency low-health precaution");
        }
        long hp = Math.round(companion.getHealth());
        long max = Math.round(companion.getMaxHealth());
        String detail = "Your body reacted to low health (" + hp + "/" + max + " HP): " + actions
                + (hitBudget ? " (yielded after safety hold budget to resume owner task)." : "; resumed previous work.");
        ReflexAccount.finished(companion, held, "shield",
                Activity.of("numen_minecraft.reflex.vital_survival", hp, max), detail);
    }

    @Override
    public BodyHold hold(NumenPlayer companion) {
        return !active ? null
                : new BodyHold(ID, "Your body is protecting itself at low health (shield/cover/eating).",
                        Activity.of("numen_minecraft.activity.vital_survival"), heldSince);
    }

    @Override
    public void stop(NumenPlayer companion, StopReason why) {
        if (why == StopReason.BODY_GONE && active) {
            finish(companion, false);
            return;
        }
        if (eating != null) {
            eating.stop();
            eating = null;
        }
        if (shielding != null) {
            shielding.stop();
            shielding = null;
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
        return "when health drops below half, your body automatically eats available food, raises a shield and retreats to cover or places an emergency wall if hostiles are near, then resumes your task";
    }
}
