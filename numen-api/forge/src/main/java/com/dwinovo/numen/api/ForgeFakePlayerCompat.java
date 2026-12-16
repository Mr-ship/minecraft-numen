package com.dwinovo.numen.api;

import com.dwinovo.numen.api.entity.NumenPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;

/** Class Enhancement protects players until they finish a client menu that a companion cannot open. */
final class ForgeFakePlayerCompat {
    private static final String STAGE = "linggango_setup_stage";
    private static final int COMPLETE = 2;

    private ForgeFakePlayerCompat() {}

    static void register(IEventBus bus) {
        if (!ModList.get().isLoaded("class_enhancement")) return;
        bus.addListener((EntityJoinLevelEvent event) -> joined(event.getEntity()));
        bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> joined(event.getEntity()));
        bus.addListener((PlayerEvent.Clone event) -> joined(event.getEntity()));
    }

    private static void joined(Entity entity) {
        if (appliesTo(entity.getClass(), entity.level().isClientSide())) {
            finishSetup(entity.getPersistentData());
        }
    }

    static boolean appliesTo(Class<? extends Entity> type, boolean clientSide) {
        return !clientSide && type == NumenPlayer.class;
    }

    // Leave the class selection itself alone. getCompound returns a detached tag if the key is missing.
    static void finishSetup(CompoundTag data) {
        CompoundTag persisted = data.getCompound(Player.PERSISTED_NBT_TAG);
        if (persisted.getInt(STAGE) < COMPLETE) {
            persisted.putInt(STAGE, COMPLETE);
            data.put(Player.PERSISTED_NBT_TAG, persisted);
        }
    }
}
