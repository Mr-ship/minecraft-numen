package com.dwinovo.numen.plugins.minecraft.tools.perception;

import com.dwinovo.numen.api.sdk.BlockAt;
import com.dwinovo.numen.api.sdk.EntityInfo;
import com.dwinovo.numen.api.sdk.ItemInfo;
import com.dwinovo.numen.api.sdk.Seen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ScanSummaryTest {
    private static BlockAt block(String name, int x) { return new BlockAt(name, new BlockPos(x, 0, 0)); }
    private static EntityInfo entity(String type, Double distance) {
        return new EntityInfo(type + "@1", type, Vec3.ZERO, Optional.empty(), Optional.empty(),
                Optional.ofNullable(distance), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    @Test void blocksSelectActualNearestAndCountAllWithoutMutatingInput() {
        List<BlockAt> all = new ArrayList<>(List.of(block("iron", 30), block("gold", -1), block("iron", 2)));
        List<BlockAt> before = List.copyOf(all);
        var summary = ScanSummary.summarizeBlocks(all, 2);
        assertEquals(3, summary.total());
        assertEquals(2, summary.shown());
        assertTrue(summary.truncated());
        assertEquals(List.of(all.get(1), all.get(2)), summary.nearest());
        assertEquals(Map.of("iron", 2, "gold", 1), summary.counts());
        assertEquals(before, all);
        assertEquals(List.of(all.get(0)), ScanSummary.summarizeBlocks(all, 1, new BlockPos(29, 0, 0)).nearest());
        assertThrows(UnsupportedOperationException.class, () -> summary.nearest().clear());
        assertThrows(UnsupportedOperationException.class, () -> summary.counts().clear());
    }

    @Test void entitiesUseDistanceIncludingDroppedItemsAndCountByEntityType() {
        Seen far = entity("zombie", 20.0);
        Seen item = new ItemInfo(entity("item", 1.0), "iron", 64, 0);
        Seen near = entity("zombie", 2.0);
        List<Seen> all = List.of(far, item, near);
        var summary = ScanSummary.summarizeEntities(all, 2);
        assertEquals(3, summary.total());
        assertEquals(2, summary.shown());
        assertTrue(summary.truncated());
        assertEquals(List.of(item, near), summary.nearest());
        assertEquals(Map.of("zombie", 2, "item", 1), summary.counts());
        assertEquals(far, all.get(0));
        assertThrows(UnsupportedOperationException.class, () -> summary.nearest().clear());
        assertThrows(UnsupportedOperationException.class, () -> summary.counts().clear());
    }

    @Test void defaultLimitIsEightForBothKinds() {
        List<BlockAt> blocks = IntStream.rangeClosed(1, 10).mapToObj(i -> block("stone", 11 - i)).toList();
        List<Seen> entities = IntStream.rangeClosed(1, 10).mapToObj(i -> (Seen) entity("pig", (double) (11 - i))).toList();
        assertEquals(8, ScanSummary.summarizeBlocks(blocks).shown());
        assertEquals(8, ScanSummary.summarizeEntities(entities).shown());
        assertEquals(blocks.get(blocks.size() - 1), ScanSummary.summarizeBlocks(blocks).nearest().get(0));
        assertEquals(entities.get(entities.size() - 1), ScanSummary.summarizeEntities(entities).nearest().get(0));
        assertEquals(Map.of("pig", 10), ScanSummary.summarizeEntities(entities).counts());
    }

    @Test void smallAndEmptyInputsAreNotTruncated() {
        assertFalse(ScanSummary.summarizeBlocks(List.of(block("stone", 1))).truncated());
        assertFalse(ScanSummary.summarizeEntities(List.of(entity("pig", 1.0))).truncated());
        assertEquals(0, ScanSummary.summarizeBlocks(List.of()).total());
        assertFalse(ScanSummary.summarizeEntities(List.of()).truncated());
        assertEquals(Map.of(), ScanSummary.summarizeEntities(List.of()).counts());
        assertFalse(ScanSummary.summarizeBlocks(List.of(block("stone", 1)), 1).truncated());
    }

    @Test void zeroOrNegativeLimitShowsCountsOnlyAndMissingDistanceSortsLast() {
        var blockSummary = ScanSummary.summarizeBlocks(List.of(block("stone", 1)), -1);
        assertEquals(0, blockSummary.shown());
        assertTrue(blockSummary.truncated());
        assertEquals(Map.of("stone", 1), blockSummary.counts());
        List<Seen> all = List.of(entity("pig", null), entity("cow", Double.NaN), entity("zombie", 3.0));
        assertEquals(all.get(all.size() - 1), ScanSummary.summarizeEntities(all, 1).nearest().get(0));
        assertEquals(0, ScanSummary.summarizeEntities(all, 0).shown());
        assertEquals(3, ScanSummary.summarizeEntities(all, 0).total());
    }
}
