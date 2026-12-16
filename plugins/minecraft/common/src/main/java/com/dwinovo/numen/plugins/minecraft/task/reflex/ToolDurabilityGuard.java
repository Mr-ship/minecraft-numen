package com.dwinovo.numen.plugins.minecraft.task.reflex;

import com.dwinovo.numen.api.config.ReflexConfig;
import com.dwinovo.numen.api.entity.BodyAction;
import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.task.reflex.PolicyReflex;
import com.dwinovo.numen.plugins.minecraft.WorkProfile;
import com.dwinovo.numen.plugins.minecraft.task.survival.SafetyReflexDecisions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Consumer;

/**
 * 工具耐久保护守卫（{@link PolicyReflex}）：挖掘前检查主手可损工具的剩余耐久，
 * 若低于等于 {@link ReflexConfig.Snapshot#toolDurabilityThreshold()}，先自动尝试切换背包里同类型健康备用工具；
 * 若无备用工具则立即拦截停挖并经 {@link NumenReflexes#alert} 写入急件通知大脑换工具，防止把镐子/斧子挖爆。
 */
public final class ToolDurabilityGuard {

    public static final String ID = "tool_durability_guard";

    public static final PolicyReflex REFLEX = new PolicyReflex(ID,
            "when a digging tool's remaining durability drops to the safety threshold, your body swaps to a healthy backup tool or stops digging and alerts you before it breaks");

    private ToolDurabilityGuard() {}

    /**
     * 校验结果。
     *
     * @param blocked    {@code true} 表示工具即将损坏且无健康备工具，必须停止本次挖掘
     * @param itemId     低耐久工具的注册名
     * @param remaining  剩余耐久
     * @param threshold  当前生效阈值
     */
    public record Check(boolean blocked, String itemId, int remaining, int threshold, String customMessage) {
        public static final Check OK = new Check(false, "", 0, 0, null);

        public Check(boolean blocked, String itemId, int remaining, int threshold) {
            this(blocked, itemId, remaining, threshold, null);
        }

        public String message() {
            if (customMessage != null && !customMessage.isEmpty()) {
                return customMessage;
            }
            return "stopped digging to protect " + itemId + " (remaining durability " + remaining
                    + " <= safety threshold " + threshold + "); switch or craft a new tool before continuing";
        }
    }

    /**
     * 挖掘一格前的双重保护检查：
     * <ol>
     *   <li>工具最低挖掘等级防呆：挖铁/金/红石/钻石矿、黑曜石、远古残骸等高价值方块时，若当前工具等级不够（挖破无掉落），
     *       自动换背包中够等级且耐久健康的工具，无合适工具则拦停预警；</li>
     *   <li>工具耐久防呆：若主手工具剩余耐久低于等于安全阈值，自动换健康备工具，无备工具则拦停预警。</li>
     * </ol>
     */
    public static Check checkBeforeDig(NumenPlayer player, BlockState targetState, Consumer<BodyAction> told) {
        if (WorkProfile.of(player).instaBreak()) {
            return Check.OK;
        }
        ReflexConfig.Snapshot cfg = ReflexConfig.current();
        ItemStack held = player.getMainHandItem();

        // 1. 高价值矿石/黑曜石挖掘等级防呆：若背包里有满足最低等级且耐久健康的合适工具，自动默默切上防止误用低级镐毁矿
        if (targetState != null && requiresHighTierTool(targetState)
                && SafetyReflexDecisions.needsBetterMiningTier(true, held.isCorrectToolForDrops(targetState), cfg)) {
            int properSlot = findHealthyCorrectTierTool(player, targetState, cfg);
            if (properSlot >= 0) {
                player.hotbar().hold(properSlot).ifPresent(told);
                held = player.getMainHandItem();
            }
        }

        // 2. 耐久防挖坏检查
        if (held.isEmpty() || !SafetyReflexDecisions.isToolDurabilityLow(
                held.isDamageableItem(), held.getMaxDamage(), held.getDamageValue(), cfg)) {
            return Check.OK;
        }

        // 先尝试从背包换一把同物品或同样高效且耐久健康的备用工具
        int backupSlot = findHealthyBackup(player, held, targetState, cfg);
        if (backupSlot >= 0) {
            player.hotbar().hold(backupSlot).ifPresent(told);
            return Check.OK;
        }

        int remaining = SafetyReflexDecisions.remainingDurability(held.getMaxDamage(), held.getDamageValue());
        String itemId = BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
        Check check = new Check(true, itemId, remaining, cfg.toolDurabilityThreshold());
        NumenReflexes.alert(player, REFLEX, check.message());
        return check;
    }

    private static boolean requiresHighTierTool(BlockState state) {
        return state.is(BlockTags.NEEDS_STONE_TOOL)
                || state.is(BlockTags.NEEDS_IRON_TOOL)
                || state.is(BlockTags.NEEDS_DIAMOND_TOOL);
    }

    private static int findHealthyCorrectTierTool(NumenPlayer player, BlockState targetState, ReflexConfig.Snapshot cfg) {
        Inventory inv = player.getInventory();
        int bestSlot = -1;
        float bestSpeed = 0f;
        for (int i = 0; i < inv.getNonEquipmentItems().size(); i++) {
            ItemStack candidate = inv.getItem(i);
            if (candidate.isEmpty() || !candidate.isCorrectToolForDrops(targetState)) {
                continue;
            }
            if (candidate.isDamageableItem() && SafetyReflexDecisions.isToolDurabilityLow(
                    true, candidate.getMaxDamage(), candidate.getDamageValue(), cfg)) {
                continue;
            }
            float speed = candidate.getDestroySpeed(targetState);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private static int findHealthyBackup(NumenPlayer player, ItemStack worn, BlockState targetState,
                                         ReflexConfig.Snapshot cfg) {
        Inventory inv = player.getInventory();
        int selected = inv.getSelectedSlot();
        int sameItemSlot = -1;
        int anyFasterSlot = -1;
        float bestSpeed = 1.0f;
        for (int i = 0; i < inv.getNonEquipmentItems().size(); i++) {
            if (i == selected) {
                continue;
            }
            ItemStack candidate = inv.getItem(i);
            if (candidate.isEmpty() || !candidate.isDamageableItem()) {
                continue;
            }
            if (SafetyReflexDecisions.isToolDurabilityLow(
                    true, candidate.getMaxDamage(), candidate.getDamageValue(), cfg)) {
                continue;
            }
            if (candidate.is(worn.getItem())) {
                sameItemSlot = i;
                break;
            }
            if (targetState != null) {
                float speed = candidate.getDestroySpeed(targetState);
                if (speed > bestSpeed) {
                    bestSpeed = speed;
                    anyFasterSlot = i;
                }
            }
        }
        return sameItemSlot >= 0 ? sameItemSlot : anyFasterSlot;
    }
}
