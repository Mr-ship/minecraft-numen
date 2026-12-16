package com.dwinovo.numen.api.knowledge;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McWikiIndexTest {

    @Test
    void loadsAllFourteenBundledTopicsAndListsThem() {
        McWikiIndex index = McWikiIndex.instance();
        assertEquals(14, index.topics().size());
        String list = index.listTopics();
        assertTrue(list.contains("11_mining_tools"));
        assertTrue(list.contains("12_combat_mobs"));
        assertTrue(list.contains("17_nether_end"));
        assertTrue(list.contains("18_fishing_brewing"));
    }

    @Test
    void searchesChineseAndEnglishQueriesWithExactNumbersAndRespectsBudget() {
        McWikiIndex index = McWikiIndex.instance();

        String diamond = index.search("钻石 矿石 Y", 3, 2200);
        assertTrue(diamond.contains("-59"), diamond);
        assertTrue(diamond.length() <= 2200);

        String creeper = index.search("creeper damage", 3, 1800);
        assertTrue(creeper.contains("43") || creeper.contains("苦力怕"), creeper);
        assertTrue(creeper.length() <= 1800);

        String farming = index.search("耕地 湿润 9", 2, 1600);
        assertTrue(farming.contains("耕地"), farming);
        assertTrue(farming.length() <= 1600);

        String anvil = index.search("铁砧 惩罚", 2, 1600);
        assertTrue(anvil.contains("铁砧"), anvil);

        String piglin = index.search("猪灵 以物易物", 2, 1800);
        assertTrue(piglin.contains("猪灵"), piglin);

        String potion = index.search("抗火 药水 酿造", 2, 1800);
        assertTrue(potion.contains("药水") || potion.contains("抗火"), potion);
    }

    @Test
    void readsTopicSummaryAndRejectsInvalidInput() {
        McWikiIndex index = McWikiIndex.instance();
        String combat = index.readTopic("12_combat_mobs", 2000);
        assertTrue(combat.contains("12_combat_mobs") && combat.contains("摘要"), combat);
        assertTrue(combat.length() <= 2000);

        String fuzzy = index.readTopic("mining", 1500);
        assertTrue(fuzzy.contains("11_mining_tools"), fuzzy);

        assertThrows(IllegalArgumentException.class, () -> index.readTopic("nonexistent_xyz", 1000));
        assertThrows(IllegalArgumentException.class, () -> index.search("   ", 3, 1000));
    }
}
