package com.dwinovo.numen.api.network.payload;

import com.dwinovo.numen.api.Constants;
import com.dwinovo.numen.api.network.ClientPayloadSink;
import com.dwinovo.numen.api.network.NumenPayload;
import com.dwinovo.numen.api.network.Wire;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.UUID;

/**
 * Server → Client：定向推送给**当前接收玩家**的好感度看板快照。
 *
 * <p>联机场景下每位玩家收到的是各个在线同伴对**他自己**的独立好感档案（主人与朋友互不串档），
 * 用于游戏内屏幕常驻好感度看板 HUD 实时展示与变动高亮提示。
 */
public record AffinityBoardPayload(List<Entry> entries) implements NumenPayload {

    public static final int MAX_ENTRIES = 32;

    public record Entry(
            UUID companionUuid,
            String companionName,
            int score,
            String tierId,
            String tierLabel,
            String mood,
            String topWish,
            int pendingWishCount,
            boolean isOwner,
            int lastDelta,
            String lastReason) {

        void write(FriendlyByteBuf buf) {
            buf.writeUUID(companionUuid);
            Wire.writeText(buf, companionName);
            buf.writeVarInt(score);
            Wire.writeText(buf, tierId);
            Wire.writeText(buf, tierLabel);
            Wire.writeText(buf, mood);
            Wire.writeText(buf, topWish);
            buf.writeVarInt(pendingWishCount);
            buf.writeBoolean(isOwner);
            buf.writeVarInt(lastDelta);
            Wire.writeText(buf, lastReason);
        }

        static Entry read(FriendlyByteBuf buf) {
            return new Entry(
                    buf.readUUID(),
                    Wire.readText(buf),
                    buf.readVarInt(),
                    Wire.readText(buf),
                    Wire.readText(buf),
                    Wire.readText(buf),
                    Wire.readText(buf),
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readVarInt(),
                    Wire.readText(buf));
        }
    }

    public static final ResourceLocation ID = new ResourceLocation(Constants.MOD_ID, "affinity_board");

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeCollection(entries, (b, e) -> e.write(b));
    }

    public static AffinityBoardPayload read(FriendlyByteBuf buf) {
        return new AffinityBoardPayload(Wire.readList(buf, MAX_ENTRIES, Entry::read));
    }

    public static void handle(AffinityBoardPayload payload) {
        ClientPayloadSink.affinityBoard.accept(payload);
    }
}
