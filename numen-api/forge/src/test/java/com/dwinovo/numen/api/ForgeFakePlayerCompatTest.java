package com.dwinovo.numen.api;

import com.dwinovo.numen.api.entity.NumenPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForgeFakePlayerCompatTest {
    private static final String PERSISTED = "PlayerPersisted";
    private static final String STAGE = "linggango_setup_stage";

    @Test
    void onlyServerSideCompanionsQualify() {
        assertTrue(ForgeFakePlayerCompat.appliesTo(NumenPlayer.class, false));
        assertFalse(ForgeFakePlayerCompat.appliesTo(NumenPlayer.class, true));
        assertFalse(ForgeFakePlayerCompat.appliesTo(ServerPlayer.class, false));
        assertFalse(ForgeFakePlayerCompat.appliesTo(FakePlayer.class, false));
    }

    @Test
    void freshSummonGetsPersistedSetupStage() {
        CompoundTag data = new CompoundTag();
        ForgeFakePlayerCompat.finishSetup(data);
        assertEquals(2, data.getCompound(PERSISTED).getInt(STAGE));
    }

    @Test
    void legacyCompanionKeepsOtherModsDataAcrossRepeatedJoins() {
        CompoundTag data = new CompoundTag();
        data.putString("unrelated", "keep");
        CompoundTag persisted = new CompoundTag();
        CompoundTag balm = new CompoundTag();
        balm.putInt("value", 17);
        persisted.put("BalmData", balm);
        data.put(PERSISTED, persisted);

        ForgeFakePlayerCompat.finishSetup(data);
        CompoundTag afterJoin = data.copy();
        ForgeFakePlayerCompat.finishSetup(data);

        assertEquals(afterJoin, data);
        assertEquals("keep", data.getString("unrelated"));
        assertEquals(2, data.getCompound(PERSISTED).getInt(STAGE));
        assertSame(balm, data.getCompound(PERSISTED).getCompound("BalmData"));
        assertEquals(17, balm.getInt("value"));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1})
    void upgradesUnfinishedStages(int stage) {
        CompoundTag data = withStage(stage);
        ForgeFakePlayerCompat.finishSetup(data);
        assertEquals(2, data.getCompound(PERSISTED).getInt(STAGE));
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3})
    void completedStagesAreLeftAlone(int stage) {
        CompoundTag data = withStage(stage);
        CompoundTag original = data.copy();
        ForgeFakePlayerCompat.finishSetup(data);
        assertEquals(original, data);
    }

    private static CompoundTag withStage(int stage) {
        CompoundTag data = new CompoundTag();
        CompoundTag persisted = new CompoundTag();
        persisted.putInt(STAGE, stage);
        data.put(PERSISTED, persisted);
        return data;
    }
}
