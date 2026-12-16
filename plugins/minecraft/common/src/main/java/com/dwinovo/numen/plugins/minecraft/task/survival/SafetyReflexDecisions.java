package com.dwinovo.numen.plugins.minecraft.task.survival;

import com.dwinovo.numen.api.config.ReflexConfig;

/**
 * 安全反射层的纯 JVM 决策表（不依赖 Minecraft 运行时），所有阈值均由 {@link ReflexConfig.Snapshot} 驱动，
 * 确保单测可直接覆盖全部触发条件、优先级、耐久守卫与抢占时长上限。
 */
public final class SafetyReflexDecisions {

    private SafetyReflexDecisions() {}

    /** 着火/岩浆脱离动作选择。 */
    public enum FireLavaAction {
        /** 无须脱离（未着火且未在岩浆中、已有火抗或开关关闭）。 */
        NONE,
        /** 用水桶浇脚下灭火/变黑曜石。 */
        WATER_BUCKET,
        /** 朝最近安全岸边游跳脱出。 */
        ESCAPE_SHORE,
        /** 脚下垫实心非可燃方块脱离岩浆。 */
        PILLAR_BLOCK
    }

    /** 低血量保命反射动作选择。 */
    public enum VitalAction {
        /** 无须保命接管。 */
        NONE,
        /** 附近有敌怪且血量低：先尝试在面向威胁处放掩体墙阻断追击/箭矢。 */
        EMERGENCY_WALL,
        /** 附近有敌怪且有盾牌：举盾并向墙边/安全方向后退。 */
        SHIELD_RETREAT,
        /** 背包有可用食物：立刻进食回复饱食度与血量。 */
        EAT
    }

    /** 血量是否低于等于低血量阈值（默认半血 50%）。 */
    public static boolean isLowHealth(float hp, float maxHp, ReflexConfig.Snapshot cfg) {
        if (maxHp <= 0f || hp <= 0f) {
            return false;
        }
        return (hp / maxHp) <= cfg.lowHealthRatio();
    }

    /** 血量是否低于等于危急血量阈值（默认 35%）。 */
    public static boolean isCriticalHealth(float hp, float maxHp, ReflexConfig.Snapshot cfg) {
        if (maxHp <= 0f || hp <= 0f) {
            return false;
        }
        return (hp / maxHp) <= cfg.criticalHealthRatio();
    }

    /**
     * 饱食度维持判断（依据 MC 机制：饱食度 ≥ 18 才自然回血，≤ 6 不能疾跑）：
     * 附近安全且有可吃安全食物时，若饱食度低于等于配置阈值（默认 14），或已经受伤且饱食度 < 18 无法自然回血，自动补吃一口。
     */
    public static boolean shouldAutoEatForHunger(
            float hp,
            float maxHp,
            int foodLevel,
            boolean hasHostiles,
            boolean canEatNow,
            ReflexConfig.Snapshot cfg) {
        if (!cfg.enableVitalSurvival() || !canEatNow || hasHostiles || maxHp <= 0f || hp <= 0f) {
            return false;
        }
        if (cfg.autoEatHungerThreshold() > 0 && foodLevel <= cfg.autoEatHungerThreshold()) {
            return true;
        }
        return hp < (maxHp - 0.5f) && foodLevel < 18;
    }

    /** 苦力怕贴脸距离（普通难度贴脸爆炸 43 点足以秒杀 20 血玩家，4.5 格内必须优先拉距）。 */
    public static final double CREEPER_DANGER_DISTANCE = 4.5;

    /** 附近出现迫近苦力怕时优先急避拉距。 */
    public static boolean shouldFleeCreeper(boolean isCreeper, double distance, ReflexConfig.Snapshot cfg) {
        return cfg.enableVitalSurvival() && isCreeper && Double.isFinite(distance) && distance <= CREEPER_DANGER_DISTANCE;
    }

    /** 持斧生物（如卫道士、猪灵蛮兵）近战命中会禁用盾牌 5 秒，此时干站举盾反而危险。 */
    public static boolean isShieldRiskyAgainstAttacker(boolean attackerHoldsAxe) {
        return attackerHoldsAxe;
    }

    /** 需要石/铁/钻石及以上挖掘等级的珍贵方块，若当前工具等级不够（挖破无掉落）必须先换合适工具或停挖。 */
    public static boolean needsBetterMiningTier(boolean blockRequiresHighTierTool, boolean currentToolCorrect,
                                                ReflexConfig.Snapshot cfg) {
        return cfg.enableMiningTierGuard() && blockRequiresHighTierTool && !currentToolCorrect;
    }

    /** 附近出现敌对生物且血量偏低时，优先逃跑而非硬刚。 */
    public static boolean shouldPreferFlee(float hp, float maxHp, boolean hasHostiles, ReflexConfig.Snapshot cfg) {
        return cfg.enableVitalSurvival() && hasHostiles && isLowHealth(hp, maxHp, cfg);
    }

    /** 是否已达到单次反射最大抢占时长（防长时间抢占主人明确下达的指令）。 */
    public static boolean holdBudgetExceeded(long heldTicks, ReflexConfig.Snapshot cfg) {
        return heldTicks >= cfg.maxReflexHoldTicks();
    }

    /** 当前是否仍处于主动让位后的冷却窗口内。 */
    public static boolean inCooldown(long nowTick, long cooldownUntilTick) {
        return nowTick < cooldownUntilTick;
    }

    /**
     * 决定着火/岩浆脱离策略：
     * 非蒸发维度且有水桶优先倒水；在岩浆中优先游向安全岸边，无岸边时用实心方块垫脚脱出。
     */
    public static FireLavaAction chooseFireLavaAction(
            boolean inLava,
            boolean onFire,
            boolean fireResistant,
            boolean hasWaterBucket,
            boolean waterEvaporates,
            boolean hasDryShore,
            boolean hasSolidBlock,
            ReflexConfig.Snapshot cfg) {
        if (!cfg.enableFireLavaEscape() || fireResistant || (!inLava && !onFire)) {
            return FireLavaAction.NONE;
        }
        if (hasWaterBucket && !waterEvaporates) {
            return FireLavaAction.WATER_BUCKET;
        }
        if (inLava) {
            if (hasDryShore) {
                return FireLavaAction.ESCAPE_SHORE;
            }
            if (hasSolidBlock) {
                return FireLavaAction.PILLAR_BLOCK;
            }
            // 即使既无水桶也无明显岸边，也尝试朝高处游跳脱出
            return FireLavaAction.ESCAPE_SHORE;
        }
        // 仅着火但无水桶（例如下界）：有安全水/岸边需求已由上层处理，这里不空占身体
        return FireLavaAction.NONE;
    }

    /**
     * 决定低血量保命动作：
     * <ul>
     *   <li>血量高于阈值或功能关闭 → {@link VitalAction#NONE}</li>
     *   <li>附近有迫近敌怪：
     *     <ul>
     *       <li>若处于危急血量或刚被远程逼近且可封墙、尚未封墙 → {@link VitalAction#EMERGENCY_WALL}</li>
     *       <li>若携带盾牌且允许举盾 → {@link VitalAction#SHIELD_RETREAT}</li>
     *       <li>否则若能进食 → {@link VitalAction#EAT}</li>
     *     </ul>
     *   </li>
     *   <li>无迫近敌怪且背包有可吃食物 → {@link VitalAction#EAT}</li>
     * </ul>
     */
    public static VitalAction chooseVitalAction(
            float hp,
            float maxHp,
            boolean hasHostiles,
            boolean canEatNow,
            boolean hasShield,
            boolean canPlaceWall,
            boolean wallPlacedRecently,
            ReflexConfig.Snapshot cfg) {
        if (!cfg.enableVitalSurvival() || !isLowHealth(hp, maxHp, cfg)) {
            return VitalAction.NONE;
        }
        if (hasHostiles) {
            if (cfg.enableEmergencyWall() && canPlaceWall && !wallPlacedRecently
                    && isCriticalHealth(hp, maxHp, cfg)) {
                return VitalAction.EMERGENCY_WALL;
            }
            if (cfg.enableShieldBlock() && hasShield) {
                return VitalAction.SHIELD_RETREAT;
            }
            if (cfg.enableEmergencyWall() && canPlaceWall && !wallPlacedRecently) {
                return VitalAction.EMERGENCY_WALL;
            }
            return canEatNow ? VitalAction.EAT : VitalAction.NONE;
        }
        return canEatNow ? VitalAction.EAT : VitalAction.NONE;
    }

    /**
     * 工具剩余耐久是否已低于等于安全阈值（默认 5 点），触发停挖换工具预警。
     *
     * @param damageable  是否为可损耗物品（{@code stack.isDamageableItem()}）
     * @param maxDamage   最大耐久
     * @param damageValue 已损耗值
     */
    public static boolean isToolDurabilityLow(boolean damageable, int maxDamage, int damageValue,
                                              ReflexConfig.Snapshot cfg) {
        if (!cfg.enableToolDurabilityGuard() || !damageable || maxDamage <= 0) {
            return false;
        }
        int remaining = Math.max(0, maxDamage - damageValue);
        return remaining <= cfg.toolDurabilityThreshold();
    }

    /** 计算剩余耐久点。 */
    public static int remainingDurability(int maxDamage, int damageValue) {
        return Math.max(0, maxDamage - damageValue);
    }
}
