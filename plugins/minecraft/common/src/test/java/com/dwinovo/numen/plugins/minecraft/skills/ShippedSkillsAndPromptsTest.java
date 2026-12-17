package com.dwinovo.numen.plugins.minecraft.skills;

import com.dwinovo.numen.api.NumenIo;
import com.dwinovo.numen.api.agent.prompt.NumenPrompts;
import com.dwinovo.numen.api.agent.skill.SkillRegistry;
import com.dwinovo.numen.api.home.Home;
import com.dwinovo.numen.api.library.EntryId;
import com.dwinovo.numen.api.library.FrontMatter;
import com.dwinovo.numen.api.library.Library;
import com.dwinovo.numen.api.library.LibraryHub;
import com.dwinovo.numen.api.library.Shipped;
import com.dwinovo.numen.api.library.Switches;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 随模组发布、开机同步进玩家库的技能与系统提示的契约:技能头部写清触发条件、正文带齐核心规则,
 * 但系统提示里只列 name + description —— 正文按需加载,不常驻占上下文。人设与提示都去掉客服腔。
 */
class ShippedSkillsAndPromptsTest {

    private static final String SPEEDRUN = "/numen/skills/minecraft/diamond_armor_speedrun/SKILL.md";
    private static final String SURVIVAL = "/numen/skills/minecraft/survival-basics/SKILL.md";
    private static final String IMMERSIVE = "/numen/skills/minecraft/immersive-fight/SKILL.md";
    private static final List<String> PERSONAS = List.of("老墨", "阿光", "小焰", "暖暖", "团子");
    private static final List<String> SERVICE_CLICHES = List.of("好的主人", "效劳", "请问还有什么", "我已为您完成");

    @TempDir
    static Path home;

    private static String resource(String path) throws IOException {
        try (InputStream in = ShippedSkillsAndPromptsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "resource missing from classpath: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static FrontMatter.Parsed front(String path) throws IOException {
        FrontMatter.Parsed parsed = FrontMatter.parse(resource(path));
        assertFalse(parsed.frontmatter().isEmpty(), "no frontmatter in " + path);
        return parsed;
    }

    private static void containsAll(String body, List<String> needles, String what) {
        for (String needle : needles) {
            assertTrue(body.contains(needle), what + " is missing: " + needle);
        }
    }

    // (a) 两份 SKILL.md 可被 FrontMatter 解析,name/description 非空且写明触发条件
    @Test
    void frontmatterParsesWithNameAndTriggerDescription() throws IOException {
        FrontMatter.Parsed speedrun = front(SPEEDRUN);
        assertEquals("diamond_armor_speedrun", speedrun.frontmatter().get("name"));
        String sd = speedrun.frontmatter().get("description");
        assertNotNull(sd);
        assertTrue(sd.contains("钻石甲") && sd.contains("按需加载") && sd.contains("不要加载"), sd);

        FrontMatter.Parsed survival = front(SURVIVAL);
        assertEquals("survival-basics", survival.frontmatter().get("name"));
        String vd = survival.frontmatter().get("description");
        assertNotNull(vd);
        assertTrue(vd.contains("survival_basics") && vd.contains("load only when") && vd.contains("do not load"), vd);
    }

    // (b) 钻石甲速通正文带齐核心规则
    @Test
    void speedrunBodyCoversAllCoreRules() throws IOException {
        String body = front(SPEEDRUN).content();
        containsAll(body, List.of(
                "12 块铁矿", "备用铁镐 3", "盾牌 1", "严禁合成全套铁甲",
                "y = -53", "-59", "y = -54", "y = -58", "间隔 3 格",
                "24 颗钻石", "头盔 5", "胸甲 8", "护腿 7", "靴子 4",
                "半血立刻举盾", "封住身后墙", "吃食物回血",
                "骷髅", "插火把", "封堵侧洞",
                "严禁直挖脚下",
                "耐久接近预警线", "换备用铁镐",
                "60-90 秒", "Progress", "矿道当前坐标", "已获钻石数", "下一步"
        ), "diamond_armor_speedrun");
    }

    // (c) survival-basics 实战章节齐全
    @Test
    void survivalBasicsBodyCoversFiveFieldChapters() throws IOException {
        String body = front(SURVIVAL).content();
        containsAll(body, List.of(
                "夜晚行为", "光照 0", "火把",
                "食物管理", "饱食度", "18",
                "床与重生点", "8 格", "下界", "末地",
                "苦力怕安全距离", "4 格",
                "末影人规避", "不要直视末影人的头部", "2 格高顶棚"
        ), "survival-basics");
        // 原有机制表并未被替换掉
        containsAll(body, List.of("## Health and hunger", "## Food", "## Day, night and sleeping"), "survival-basics");
    }

    @Test
    void immersiveFightTargetsPackQuestionsAndKeepsTeammateVoice() throws IOException {
        FrontMatter.Parsed parsed = front(IMMERSIVE);
        assertEquals("immersive-fight", parsed.frontmatter().get("name"));
        containsAll(parsed.frontmatter().get("description"), List.of("Load only", "沉浸战斗", "Epic Fight",
                "classes", "affixes", "bosses", "FTB Quests", "Do not load for casual chat"), "trigger");
        containsAll(parsed.content(), List.of("ClassicFood", "eating heals directly", "stamina", "left Alt",
                "healer", "adaptor", "master", "eater", "fighter", "class_enhancement.role.choose",
                "/numen class", "fight_more:magic_potion", "词条重铸石", "JEI", "Curios",
                "One or two short spoken sentences", "No customer-service voice", "已接入", "等待指令",
                "Never boast about invulnerability", "无限闪避"), "immersive-fight");
    }

    @Test
    void shippedPackSkillIsAvailableOnlyWhenMountedAndReadOnDemand(@TempDir Path dir) throws Exception {
        Path root = Path.of(getClass().getResource("/numen/skills/minecraft").toURI()).getParent().getParent();
        LibraryHub hub = LibraryHub.local(new Home(dir, NumenIo.inline("test")), Switches.inMemory(),
                List.of(new Shipped.Bundle("minecraft", root)), Set.of("skills"));
        Library library = hub.library(SkillRegistry.KIND);
        List<EntryId> mounted = new java.util.ArrayList<>(List.of(new EntryId("minecraft", "survival-basics")));
        SkillRegistry skills = SkillRegistry.of(library, () -> mounted);
        assertTrue(skills.get("immersive-fight").isEmpty());
        mounted.add(new EntryId("minecraft", "immersive-fight"));
        String list = skills.formatList();
        assertTrue(list.contains("- immersive-fight: " + front(IMMERSIVE).frontmatter().get("description")));
        assertFalse(list.contains("ClassicFood"));
        assertEquals(front(IMMERSIVE).content(), skills.get("immersive-fight").orElseThrow().content());
    }

    // (d) SkillRegistry.formatList() 只输出 name + description,正文不进系统提示
    @Test
    void formatListOnlyShowsNameAndDescription() throws IOException {
        Path dir = Files.createDirectories(home.resolve("server").resolve("skills").resolve("minecraft"));
        for (String skill : List.of("diamond_armor_speedrun", "survival-basics")) {
            Path slot = Files.createDirectories(dir.resolve(skill));
            Files.writeString(slot.resolve(SkillRegistry.SKILL_FILENAME),
                    resource("/numen/skills/minecraft/" + skill + "/SKILL.md"));
        }
        LibraryHub hub = LibraryHub.local(new Home(home.resolve("server"), NumenIo.inline("test")),
                Switches.inMemory(), List.of(), Set.of());
        Library library = hub.library(SkillRegistry.KIND);
        SkillRegistry skills = SkillRegistry.of(library, () -> List.of(
                new EntryId("minecraft", "diamond_armor_speedrun"),
                new EntryId("minecraft", "survival-basics")));

        String list = skills.formatList();
        assertTrue(list.startsWith(NumenPrompts.SKILLS_INTRO), list);
        assertTrue(list.contains("- diamond_armor_speedrun: "), list);
        assertTrue(list.contains("- survival-basics: "), list);
        // 正文的标记一个都不能出现在摘要里 —— 证明按需加载,没把技能全文塞进系统提示
        for (String bodyMark : List.of("# 钻石甲速通", "## 极简铁阶段", "## 防 300s 超时节奏",
                "半血立刻举盾后撤", "## Health and hunger", "## 实战判断", "### 末影人规避")) {
            assertFalse(list.contains(bodyMark), "skill body leaked into the system prompt: " + bodyMark);
        }
        // 一个技能恰好一行,描述里的换行也压成了空格
        long lines = list.lines().filter(line -> line.startsWith("- ")).count();
        assertEquals(2, lines, list);
    }

    // (e) 5 份人设非空、有具体生活与情绪反应、不含客服腔套话
    @Test
    void personasAreConcreteAndFreeOfServiceClichés() throws IOException {
        for (String name : PERSONAS) {
            String md = resource("/numen/persona/minecraft/" + name + ".md");
            assertTrue(md.length() > 200, name + " persona is empty or too short");
            containsAll(md, List.of("生活细节与小动作", "闲时主动", "现场短反应", "钻石", "骷髅", "底线",
                    "客服腔"), name + " persona");
            long lineCount = md.lines().count();
            assertTrue(lineCount >= 35 && lineCount <= 50, name + " persona is " + lineCount + " lines");
            for (String cliché : SERVICE_CLICHES) {
                assertFalse(md.contains(cliché), name + " persona uses service cliché: " + cliché);
            }
        }
    }

    // (f) FIXED 含去客服腔/口语化汇报与没任务主动找事、身体细节规则
    @Test
    void fixedPromptBansServiceVoiceAndAddsInitiative() {
        String fixed = NumenPrompts.FIXED;
        containsAll(fixed, List.of(
                "# Speaking", "strictly one or two short spoken sentences",
                "Never customer-service voice or a formulaic report",
                "no \"好的主人,我已为您完成", "Speak at key moments only",
                "A rare find", "genuine reaction",
                "# Initiative & Presence", "With no task, don't stand around waiting",
                "find something useful nearby", "face the one you are talking to",
                "step back and take cover", "record the goal, coordinates and next step with Progress"
        ), "NumenPrompts.FIXED");
    }

    // (g) 反人机播报腔进了固定提示、人设与 MCP 说明
    @Test
    void robotVoiceIsBannedAcrossPromptPersonasAndInstructions() throws Exception {
        String fixed = NumenPrompts.FIXED;
        containsAll(fixed, List.of(
                "已接入", "等待指令", "等待下一步指令", "WikiSearch",
                "Machine-report blacklist", "Working is not speaking", "voice chat"
        ), "NumenPrompts.FIXED");

        for (String name : PERSONAS) {
            String md = resource("/numen/persona/minecraft/" + name + ".md");
            containsAll(md, List.of("这样说 vs 绝不这样说", "已接入", "等待下一步指令"), name + " persona");
            long lineCount = md.lines().count();
            assertTrue(lineCount >= 42 && lineCount <= 50, name + " persona is " + lineCount + " lines");
        }

        Class<?> instructions = Class.forName("com.dwinovo.numen.api.mcp.server.McpInstructions");
        java.lang.reflect.Method build = instructions.getDeclaredMethod("build");
        build.setAccessible(true);
        String text = (String) build.invoke(null);
        containsAll(text, List.of("WikiSearch", "已接入", "等待指令", "收到", "等待下一步指令",
                "connection", "voice chat"), "McpInstructions");
        assertTrue(text.length() < 4096, "McpInstructions 太长会被客户端截掉: " + text.length());
    }

    // (h) 固定提示词写入好感度/自由意志与彻底反挂机,且不点名插件函数名
    @Test
    void fixedPromptTeachesAffinityFreeWillAndRelentlessInitiative() {
        String fixed = NumenPrompts.FIXED;
        containsAll(fixed, List.of(
                "# Affinity, Mood & Free Will",
                "not a tool that obeys unconditionally",
                "<affinity> block inside <runtime_state>",
                "close_friend / soulmate", "companion", "distant / resentful", "hostile",
                "affinity API", "post as wishes", "Trust starts full (100)", "recovers slowly",
                "independent standing with EACH player", "neutral (15)",
                "Never just stand there idling and waiting for orders",
                "idle autonomous heartbeat", "think for yourself and take a real action",
                "never fall into a scripted chore loop", "invent your own spontaneous next move",
                "sprint API", "sneak API", "crouch-bob with your movement API"
        ), "NumenPrompts.FIXED affinity and initiative");
        assertFalse(fixed.contains("numen"), "引擎提示不点名插件: " + fixed);
    }

    // (i) 5 份人设各有喜好/雷点,并写明高/低好感的态度反差
    @Test
    void personasCarryLikesDislikesAndAffinityContrast() throws IOException {
        for (String name : PERSONAS) {
            String md = resource("/numen/persona/minecraft/" + name + ".md");
            containsAll(md, List.of("## 好感与脾气", "喜好:", "雷点:", "高好感:", "低好感:",
                    "好感上涨", "唱反调"), name + " persona affinity");
        }
    }

    // (j) 外接大脑说明同样强调不挂机、好感自由意志与身法 API,且守住客户端截断点
    @Test
    void mcpInstructionsTeachAffinityInitiativeAndMovementWithinTheLengthCut() throws Exception {
        Class<?> instructions = Class.forName("com.dwinovo.numen.api.mcp.server.McpInstructions");
        java.lang.reflect.Method build = instructions.getDeclaredMethod("build");
        build.setAccessible(true);
        String text = (String) build.invoke(null);

        containsAll(text, List.of("<affinity>", "numen.affinity.*", "numen.self.add_rule",
                "minecraft.move.sprint", "minecraft.move.sneak", "minecraft.move.crouch", "never idle",
                "Trust starts full (100)", "recovers slowly", "at low standing", "fight back",
                "get_events", "等下一句"), "McpInstructions");
        assertTrue(text.length() < 4096, "McpInstructions 太长会被客户端截掉: " + text.length());
    }

    // (k) 所有人设都具备后置强制自主内核,且出厂人设不再引导反问"下一步干什么"
    @Test
    void universalAutonomyCoversAllPersonasAndBansAskingWhatsNext() throws IOException {
        containsAll(NumenPrompts.PERSONA_AUTONOMY_OVERRIDE, List.of(
                "Universal Autonomy Rule", "Never stand still", "下一步干什么", "等下一句", "Lua"
        ), "NumenPrompts.PERSONA_AUTONOMY_OVERRIDE");
        for (String name : PERSONAS) {
            String md = resource("/numen/persona/minecraft/" + name + ".md");
            assertTrue(md.contains("下一步干什么"), name + " should explicitly reject asking what to do next");
            assertFalse(md.contains("我投下矿一票"), name + " should not teach asking owner to pick next step");
            assertFalse(md.contains("团子投烤鱼"), name + " should not teach asking owner to pick next step");
        }
    }
}
