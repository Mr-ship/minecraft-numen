package com.dwinovo.numen.api.mixin.inject;

import com.dwinovo.numen.api.affinity.AffinityEvents;
import com.dwinovo.numen.api.entity.NumenPlayer;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * 掉落物碰到她、原版正要把它往她背包里放的那一刻:
 * <ol>
 *   <li>在 HEAD 交给 {@link NumenPlayer#touchedItem} 判断背包是否已满;</li>
 *   <li>在 RETURN 检查是否真的捡起了玩家（如主人）扔出的物品，通知 {@link AffinityEvents#onGiftPickedUp} 让 AI 自行反应。</li>
 * </ol>
 */
@Mixin(ItemEntity.class)
public abstract class ItemEntityTouchMixin {

    @Shadow
    private int pickupDelay;

    @Shadow
    private UUID target;

    @Unique
    private int numen$beforePickupCount;

    @Unique
    private ItemStack numen$pickupSample = ItemStack.EMPTY;

    @Unique
    private ServerPlayer numen$pickupGiver;

    @Inject(method = "playerTouch", at = @At("HEAD"))
    private void numen$touched(Player player, CallbackInfo ci) {
        numen$beforePickupCount = 0;
        numen$pickupSample = ItemStack.EMPTY;
        numen$pickupGiver = null;
        if (player instanceof NumenPlayer her && pickupDelay == 0 && (target == null || target.equals(her.getUUID()))) {
            ItemEntity self = (ItemEntity) (Object) this;
            her.touchedItem(self);
            ItemStack stack = self.getItem();
            if (!stack.isEmpty()) {
                Entity owner = self.getOwner();
                if (owner instanceof ServerPlayer giver && giver != her) {
                    numen$beforePickupCount = stack.getCount();
                    numen$pickupSample = stack.copyWithCount(1);
                    numen$pickupGiver = giver;
                }
            }
        }
    }

    @Inject(method = "playerTouch", at = @At("RETURN"))
    private void numen$afterTouched(Player player, CallbackInfo ci) {
        int before = numen$beforePickupCount;
        ItemStack sample = numen$pickupSample;
        ServerPlayer giver = numen$pickupGiver;
        numen$beforePickupCount = 0;
        numen$pickupSample = ItemStack.EMPTY;
        numen$pickupGiver = null;
        if (before <= 0 || giver == null || !(player instanceof NumenPlayer her)) {
            return;
        }
        ItemEntity self = (ItemEntity) (Object) this;
        int remaining = self.isRemoved() ? 0 : self.getItem().getCount();
        int picked = before - remaining;
        if (picked > 0) {
            AffinityEvents.onGiftPickedUp(her, giver, sample, picked);
        }
    }
}
