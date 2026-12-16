package com.dwinovo.numen.api;

import com.dwinovo.numen.api.ForgeClassCompat.ClassInfo;
import com.dwinovo.numen.api.plugin.PluginRoster;
import com.dwinovo.numen.api.plugin.PluginSwitches;
import com.dwinovo.numen.api.sdk.ApiTester;
import com.dwinovo.numen.api.store.JsonDoc;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForgeClassCompatTest {

    private static final List<ClassInfo> SAMPLE = List.of(
            new ClassInfo("healer", "疗愈师", "无限治疗药水", "续航"),
            new ClassInfo("adaptor", "冒险家", "夜视/水肺/防火", "探索"),
            new ClassInfo("master", "巧斗士", "闪避加速与格挡护盾", "操作"),
            new ClassInfo("eater", "贪食者", "吃不同食物叠伤害吸收", "生存"),
            new ClassInfo("fighter", "刀剑客", "轻武器移速/重武器减伤", "输出")
    );

    @Test
    void stripsMinecraftFormattingCodes() {
        assertEquals("疗愈师", ForgeClassCompat.stripFormatting("§l疗愈师"));
        assertEquals("刀剑客", ForgeClassCompat.stripFormatting(" §6§l刀剑客§r "));
        assertEquals("", ForgeClassCompat.stripFormatting(null));
    }

    @Test
    void matchesByIdOrDisplayNameCaseInsensitively() {
        assertEquals(Optional.of(SAMPLE.get(0)), ForgeClassCompat.matchClass(SAMPLE, "healer"));
        assertEquals(Optional.of(SAMPLE.get(0)), ForgeClassCompat.matchClass(SAMPLE, "HEALER"));
        assertEquals(Optional.of(SAMPLE.get(0)), ForgeClassCompat.matchClass(SAMPLE, "疗愈师"));
        assertEquals(Optional.of(SAMPLE.get(0)), ForgeClassCompat.matchClass(SAMPLE, "\"疗愈师\""));
        assertEquals(Optional.of(SAMPLE.get(4)), ForgeClassCompat.matchClass(SAMPLE, "§l刀剑客"));
        assertTrue(ForgeClassCompat.matchClass(SAMPLE, "mage").isEmpty());
        assertTrue(ForgeClassCompat.matchClass(SAMPLE, "   ").isEmpty());
    }

    @Test
    void grantsStarterGearOnlyOnFirstSelection() {
        CompoundTag data = new CompoundTag();
        assertTrue(ForgeClassCompat.shouldGrantStarterGear(null, data));
        assertTrue(ForgeClassCompat.shouldGrantStarterGear("", data));
        assertFalse(ForgeClassCompat.shouldGrantStarterGear("healer", data));

        // 标记已领过初始装备后，即使清空职业再重选也不重复刷装备
        ForgeClassCompat.markStarterGearGranted(data);
        assertFalse(ForgeClassCompat.shouldGrantStarterGear(null, data));
    }

    @Test
    void formatsBodyStateForSelectedAndUnselected() {
        assertEquals("<class id=\"healer\" name=\"疗愈师\"/>",
                ForgeClassCompat.formatBodyState("healer", SAMPLE));
        String unselected = ForgeClassCompat.formatBodyState(null, SAMPLE);
        assertTrue(unselected.startsWith("<class status=\"unselected\" available=\""));
        assertTrue(unselected.contains("healer(疗愈师)"));
        assertTrue(unselected.contains("fighter(刀剑客)"));
        assertEquals("", ForgeClassCompat.formatBodyState(null, List.of()));

        // XML 特殊字符转义
        List<ClassInfo> special = List.of(new ClassInfo("a&b", "A\"<B>", "", ""));
        assertEquals("<class id=\"a&amp;b\" name=\"A&quot;&lt;B&gt;\"/>",
                ForgeClassCompat.formatBodyState("a&b", special));
    }

    @Test
    void classApiPassesApiTesterLintCleanly(@TempDir Path dir) {
        PluginSwitches switches = new PluginSwitches(
                new JsonDoc(dir.resolve(PluginSwitches.FILE), JsonDoc.Format.of(1), NumenIo.inline("test")));
        PluginRoster roster = new PluginRoster(() -> switches, id -> PluginRoster.Meta.NONE);
        NumenPlugins.useRoster(roster);
        NumenPlugins.register(ForgeClassCompat.NAMESPACE, ForgeClassCompat::setup);
        List<ApiTester.Lint> lints = ApiTester.lint().stream()
                .filter(l -> l.where().startsWith(ForgeClassCompat.NAMESPACE + "."))
                .toList();
        assertTrue(lints.isEmpty(), "ClassApi lint issues: " + lints);
    }
}
