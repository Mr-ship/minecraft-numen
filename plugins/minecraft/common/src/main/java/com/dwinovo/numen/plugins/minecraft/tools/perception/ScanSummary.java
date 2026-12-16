package com.dwinovo.numen.plugins.minecraft.tools.perception;

import com.dwinovo.numen.api.sdk.BlockAt;
import com.dwinovo.numen.api.sdk.EntityInfo;
import com.dwinovo.numen.api.sdk.ItemInfo;
import com.dwinovo.numen.api.sdk.Seen;
import net.minecraft.core.BlockPos;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 扫描结果的有限明细与全量计数;不读世界,不改输入。 */
public final class ScanSummary {
    public static final int DEFAULT_LIMIT = 8;

    private ScanSummary() {}

    public record BlockSummary(int total, int shown, boolean truncated, List<BlockAt> nearest,
                               Map<String, Integer> counts) {
        public BlockSummary {
            nearest = List.copyOf(nearest);
            counts = Collections.unmodifiableMap(new LinkedHashMap<>(counts));
        }
    }

    public record EntitySummary(int total, int shown, boolean truncated, List<Seen> nearest,
                                Map<String, Integer> counts) {
        public EntitySummary {
            nearest = List.copyOf(nearest);
            counts = Collections.unmodifiableMap(new LinkedHashMap<>(counts));
        }
    }

    public static BlockSummary summarizeBlocks(List<BlockAt> all) { return summarizeBlocks(all, DEFAULT_LIMIT); }

    /** BlockAt 只有坐标;没有扫描原点时按距坐标原点排序。世界查询应传入扫描中心。 */
    public static BlockSummary summarizeBlocks(List<BlockAt> all, int limit) {
        return summarizeBlocks(all, limit, BlockPos.ZERO);
    }

    public static BlockSummary summarizeBlocks(List<BlockAt> all, int limit, BlockPos origin) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        all.forEach(block -> counts.merge(block.name(), 1, Integer::sum));
        List<BlockAt> nearest = all.stream().sorted(Comparator.comparingDouble(block -> block.pos().distSqr(origin)))
                .limit(Math.max(0, limit)).toList();
        return new BlockSummary(all.size(), nearest.size(), nearest.size() < all.size(), nearest, counts);
    }

    public static EntitySummary summarizeEntities(List<Seen> all) { return summarizeEntities(all, DEFAULT_LIMIT); }

    public static EntitySummary summarizeEntities(List<Seen> all, int limit) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        all.forEach(seen -> counts.merge(entity(seen).type(), 1, Integer::sum));
        List<Seen> nearest = all.stream().sorted(Comparator.comparingDouble(seen ->
                        entity(seen).distance().filter(Double::isFinite).orElse(Double.POSITIVE_INFINITY)))
                .limit(Math.max(0, limit)).toList();
        return new EntitySummary(all.size(), nearest.size(), nearest.size() < all.size(), nearest, counts);
    }

    private static EntityInfo entity(Seen seen) {
        return switch (seen) {
            case EntityInfo entity -> entity;
            case ItemInfo item -> item.entity();
        };
    }
}
