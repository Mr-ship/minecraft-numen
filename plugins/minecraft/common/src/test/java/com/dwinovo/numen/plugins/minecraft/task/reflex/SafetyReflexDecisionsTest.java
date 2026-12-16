package com.dwinovo.numen.plugins.minecraft.task.reflex;

import com.dwinovo.numen.api.config.ReflexConfig;
import com.dwinovo.numen.plugins.minecraft.task.chain.VitalSurvivalChain;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions.FireLavaAction;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions.VitalAction;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 安全反射触发决策单测：验证半血进食、举盾撤退、低血危急封墙、低血优先逃跑、
 * 着火/岩浆水桶与上岸/垫脚脱离、工具耐久阈值停挖、以及抢占时长上限与冷却。
 */
class SafetyReflexDecisionsTest {

    private static final ReflexConfig.Snapshot DEF = ReflexConfig.Snapshot.DEFAULTS;

    @Test
    void lowHealthWithoutHostilesTriggersEatWhenFoodAvailable() {
        assertEquals(VitalAction.EAT,
                SafetyReflexDecisions.chooseVitalAction(10f, 20f, false, true, true, true, false, DEF));
        assertEquals(VitalAction.NONE,
                SafetyReflexDecisions.chooseVitalAction(14f, 20f, false, true, true, true, false, DEF),
                "血量高于半血阈值时不抢占");
        assertEquals(VitalAction.NONE,
                SafetyReflexDecisions.chooseVitalAction(8f, 20f, false, false, false, false, false, DEF),
                "无食物且无威胁时不空占身体");
    }

    @Test
    void lowHealthWithHostilesPrefersShieldRetreatOrEmergencyWallAndFlee() {
        // 半血(10/20)遇敌且有盾 → 举盾后退掩护
        assertEquals(VitalAction.SHIELD_RETREAT,
                SafetyReflexDecisions.chooseVitalAction(10f, 20f, true, true, true, true, false, DEF));
        // 危急血量(6/20 <= 35%)遇敌且可封墙 → 优先放掩体墙阻挡箭矢/追兵
        assertEquals(VitalAction.EMERGENCY_WALL,
                SafetyReflexDecisions.chooseVitalAction(6f, 20f, true, true, true, true, false, DEF));
        // 刚封过墙后马上切到举盾后退
        assertEquals(VitalAction.SHIELD_RETREAT,
                SafetyReflexDecisions.chooseVitalAction(6f, 20f, true, true, true, true, true, DEF));
        // 低血遇敌强制优先逃跑而不是继续任务/硬刚
        assertTrue(SafetyReflexDecisions.shouldPreferFlee(9f, 20f, true, DEF));
        assertFalse(SafetyReflexDecisions.shouldPreferFlee(16f, 20f, true, DEF));
    }

    @Test
    void fireAndLavaEscapeChoosesWaterShoreOrPillar() {
        // 主世界有水桶：优先倒水灭火/浇岩浆
        assertEquals(FireLavaAction.WATER_BUCKET,
                SafetyReflexDecisions.chooseFireLavaAction(true, true, false, true, false, true, true, DEF));
        // 下界水会蒸发，有干地岸边时游上岸
        assertEquals(FireLavaAction.ESCAPE_SHORE,
                SafetyReflexDecisions.chooseFireLavaAction(true, true, false, true, true, true, true, DEF));
        // 岩浆中无水桶无干岸有方块：垫脚脱离
        assertEquals(FireLavaAction.PILLAR_BLOCK,
                SafetyReflexDecisions.chooseFireLavaAction(true, true, false, false, false, false, true, DEF));
        // 已有火抗药水时不触发脱离
        assertEquals(FireLavaAction.NONE,
                SafetyReflexDecisions.chooseFireLavaAction(true, true, true, true, false, true, true, DEF));
    }

    @Test
    void toolDurabilityGuardStopsBeforeBreakingAndRespectsThreshold() {
        // 铁镐满耐久 250：剩 6 点不拦，剩 5 点(<= 默认阈值 5) 拦截停挖
        assertFalse(SafetyReflexDecisions.isToolDurabilityLow(true, 250, 244, DEF));
        assertTrue(SafetyReflexDecisions.isToolDurabilityLow(true, 250, 245, DEF));
        assertTrue(SafetyReflexDecisions.isToolDurabilityLow(true, 250, 249, DEF));
        assertFalse(SafetyReflexDecisions.isToolDurabilityLow(false, 0, 0, DEF));

        // 提高自定义阈值到 15
        ReflexConfig.Snapshot custom = new ReflexConfig.Snapshot(
                0.5, 0.35, 16.0, 15, 120, 40, true, true, true, true, true);
        assertTrue(SafetyReflexDecisions.isToolDurabilityLow(true, 250, 235, custom));
        assertFalse(SafetyReflexDecisions.isToolDurabilityLow(true, 250, 234, custom));
    }

    @Test
    void holdBudgetAndCooldownPreventInfinitePreemptionOfOwnerTask() {
        assertFalse(SafetyReflexDecisions.holdBudgetExceeded(199, DEF));
        assertTrue(SafetyReflexDecisions.holdBudgetExceeded(200, DEF));
        assertTrue(SafetyReflexDecisions.inCooldown(1059, 1060));
        assertFalse(SafetyReflexDecisions.inCooldown(1060, 1060));
    }

    @Test
    void knowledgeDrivenSurvivalGuardsWorkAsExpected() {
        // 知识库第 9 章：自然回血要求饱食度 >= 18；受伤且饱食度 16 时应顺手补食，满血且饱食度 10~16 不越权抢占
        assertTrue(SafetyReflexDecisions.shouldAutoEatForHunger(15f, 20f, 16, false, true, DEF));
        assertFalse(SafetyReflexDecisions.shouldAutoEatForHunger(20f, 20f, 16, false, true, DEF));
        assertFalse(SafetyReflexDecisions.shouldAutoEatForHunger(20f, 20f, 10, false, true, DEF));
        // 饱食度 <= 6（无法疾跑危险线）即使满血也顺手补食保逃生能力
        assertTrue(SafetyReflexDecisions.shouldAutoEatForHunger(20f, 20f, 6, false, true, DEF));
        // 遇敌时不抢主保命逻辑
        assertFalse(SafetyReflexDecisions.shouldAutoEatForHunger(15f, 20f, 12, true, true, DEF));

        // 知识库第 12 章：苦力怕 4.5 格内贴脸必急避，持斧怪会破盾
        assertTrue(SafetyReflexDecisions.shouldFleeCreeper(true, 4.0, DEF));
        assertFalse(SafetyReflexDecisions.shouldFleeCreeper(true, 6.0, DEF));
        assertFalse(SafetyReflexDecisions.shouldFleeCreeper(false, 2.0, DEF));
        assertTrue(SafetyReflexDecisions.isShieldRiskyAgainstAttacker(true));
        assertFalse(SafetyReflexDecisions.isShieldRiskyAgainstAttacker(false));

        // 知识库第 11 章：高价值矿石/黑曜石若工具等级不够必须拦停或先换工具
        assertTrue(SafetyReflexDecisions.needsBetterMiningTier(true, false, DEF));
        assertFalse(SafetyReflexDecisions.needsBetterMiningTier(true, true, DEF));
        assertFalse(SafetyReflexDecisions.needsBetterMiningTier(false, false, DEF));
    }

    @Test
    void recognizesImmersiveFightHealerPotionWithoutHardDependency() {
        assertTrue(VitalSurvivalChain.isInstantHealModItem(new ResourceLocation("fight_more", "magic_potion")));
        assertFalse(VitalSurvivalChain.isInstantHealModItem(new ResourceLocation("minecraft", "potion")));
        assertFalse(VitalSurvivalChain.isInstantHealModItem(null));
    }
}
