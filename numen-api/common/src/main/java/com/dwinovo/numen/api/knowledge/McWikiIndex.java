package com.dwinovo.numen.api.knowledge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 离线内置的中文 Minecraft 权威机制知识库检索引擎（覆盖 14 个核心机制专题与 AI 常见错误避坑表）。
 *
 * <p>平时 0 token 常驻占用；内置大脑与外接 MCP 大脑遇到机制/数值问题时按需调用 {@code WikiSearch} 秒查，
 * 输出严格截断在预算内且绝不在行中断裂。
 */
public final class McWikiIndex {

    private static final String BASE = "/numen/knowledge/mc_wiki/";
    private static final String MANIFEST = BASE + "manifest.json";
    public static final int DEFAULT_LIMIT = 3;
    public static final int DEFAULT_MAX_CHARS = 2200;

    /** 高频英→中术语扩展，确保外接或英文思考的模型搜英文词也能直接命中中文精确表格。 */
    private static final Map<String, List<String>> SYNONYMS = Map.ofEntries(
            Map.entry("diamond", List.of("钻石", "钻石矿石")),
            Map.entry("iron", List.of("铁", "铁矿", "铁锭")),
            Map.entry("pickaxe", List.of("镐", "挖掘", "耐久")),
            Map.entry("durability", List.of("耐久", "修复")),
            Map.entry("mining", List.of("挖掘", "矿石", "硬度")),
            Map.entry("ore", List.of("矿石", "分布")),
            Map.entry("obsidian", List.of("黑曜石")),
            Map.entry("creeper", List.of("苦力怕", "爆炸")),
            Map.entry("skeleton", List.of("骷髅", "箭")),
            Map.entry("enderman", List.of("末影人", "末影珍珠")),
            Map.entry("zombie", List.of("僵尸")),
            Map.entry("vindicator", List.of("卫道士", "斧", "盾牌")),
            Map.entry("shield", List.of("盾牌", "格挡")),
            Map.entry("armor", List.of("盔甲", "减伤", "保护")),
            Map.entry("spawn", List.of("刷怪", "生物生成", "光照")),
            Map.entry("food", List.of("食物", "饱和度", "饥饿")),
            Map.entry("hunger", List.of("饥饿", "饱食度", "回血")),
            Map.entry("heal", List.of("回血", "生命恢复")),
            Map.entry("farm", List.of("农业", "耕地", "湿润", "作物")),
            Map.entry("wheat", List.of("小麦", "耕地", "作物")),
            Map.entry("breed", List.of("繁殖", "动物")),
            Map.entry("tame", List.of("驯服", "骑乘")),
            Map.entry("furnace", List.of("熔炉", "烧炼", "燃料")),
            Map.entry("smelt", List.of("烧炼", "熔炉", "高炉")),
            Map.entry("fuel", List.of("燃料", "煤炭")),
            Map.entry("bed", List.of("床", "睡觉", "重生点")),
            Map.entry("lava", List.of("熔岩", "岩浆", "着火")),
            Map.entry("drown", List.of("溺水", "氧气")),
            Map.entry("fall", List.of("摔落", "伤害")),
            Map.entry("portal", List.of("传送门", "下界", "末地")),
            Map.entry("redstone", List.of("红石", "充能", "中继器")),
            Map.entry("enchant", List.of("附魔", "魔咒", "书架")),
            Map.entry("anvil", List.of("铁砧", "累积惩罚", "修复")),
            Map.entry("mending", List.of("经验修补")),
            Map.entry("fortune", List.of("时运")),
            Map.entry("villager", List.of("村民", "交易", "工作站")),
            Map.entry("trade", List.of("交易", "村民", "补货", "折扣")),
            Map.entry("raid", List.of("袭击", "不祥")),
            Map.entry("nether", List.of("下界", "猪灵", "远古残骸")),
            Map.entry("netherite", List.of("下界合金", "远古残骸", "锻造")),
            Map.entry("debris", List.of("远古残骸", "下界合金")),
            Map.entry("piglin", List.of("猪灵", "以物易物")),
            Map.entry("dragon", List.of("末影龙", "末地")),
            Map.entry("elytra", List.of("鞘翅", "末地船")),
            Map.entry("fish", List.of("钓鱼", "宝藏")),
            Map.entry("potion", List.of("药水", "酿造")),
            Map.entry("brew", List.of("酿造", "药水")),
            Map.entry("fire_resistance", List.of("抗火", "药水")),
            Map.entry("mistake", List.of("常见错误")),
            Map.entry("error", List.of("常见错误"))
    );

    public record Topic(String id, String file, String title, List<String> keywords, List<Section> sections) {}

    public record Section(String topicId, String topicTitle, String heading, String body, String lowerHeading, String lowerBody) {}

    private static volatile McWikiIndex instance;

    private final List<Topic> topics;
    private final Map<String, Topic> byId;
    private final List<Section> allSections;

    private McWikiIndex(List<Topic> topics) {
        this.topics = List.copyOf(topics);
        Map<String, Topic> map = new LinkedHashMap<>();
        List<Section> sections = new ArrayList<>();
        for (Topic t : topics) {
            map.put(t.id(), t);
            sections.addAll(t.sections());
        }
        this.byId = Map.copyOf(map);
        this.allSections = List.copyOf(sections);
    }

    public static McWikiIndex instance() {
        McWikiIndex cur = instance;
        if (cur != null) {
            return cur;
        }
        synchronized (McWikiIndex.class) {
            if (instance == null) {
                instance = loadFromClasspath();
            }
            return instance;
        }
    }

    public List<Topic> topics() {
        return topics;
    }

    /** 列出全部内置专题的紧凑目录。 */
    public String listTopics() {
        StringBuilder sb = new StringBuilder();
        sb.append("内置 Minecraft 机制知识库（共 ").append(topics.size()).append(" 个专题，使用 command=\"search\" 查具体问题，或 command=\"topic\" 读专题摘要）：\n");
        for (Topic t : topics) {
            sb.append("- ").append(t.id()).append(" : ").append(t.title())
                    .append("（").append(t.sections().size()).append(" 节）\n");
        }
        return sb.toString().stripTrailing();
    }

    /** 读取指定专题的「给 AI 的一页摘要」+「常见错误」+ 小节目录。支持精确 id 或关键词模糊定位。 */
    public String readTopic(String topicQuery, int maxChars) {
        if (topicQuery == null || topicQuery.isBlank()) {
            throw new IllegalArgumentException("topic is required for command=topic");
        }
        Topic topic = resolveTopic(topicQuery.strip());
        if (topic == null) {
            throw new IllegalArgumentException("unknown topic: " + topicQuery + ". Use command=list to see valid topics.");
        }
        int budget = clampBudget(maxChars);
        StringBuilder sb = new StringBuilder();
        sb.append("# [").append(topic.id()).append("] ").append(topic.title()).append("\n\n");

        // 优先输出一页摘要与常见错误两节
        List<Section> priority = new ArrayList<>();
        List<String> toc = new ArrayList<>();
        for (Section s : topic.sections()) {
            toc.add(s.heading());
            if (s.heading().contains("摘要") || s.heading().contains("常见错误")
                    || s.heading().contains("高频机制直答") || s.heading().contains("怎么读")
                    || topic.sections().size() <= 3) {
                priority.add(s);
            }
        }
        if (priority.isEmpty() && !topic.sections().isEmpty()) {
            priority.add(topic.sections().get(0));
        }

        for (Section s : priority) {
            sb.append("## ").append(s.heading()).append("\n").append(s.body()).append("\n\n");
        }
        sb.append("## 本章全部小节（可用 search 按小节关键词精查）\n");
        for (String h : toc) {
            sb.append("- ").append(h).append("\n");
        }
        return truncateAtLine(sb.toString().stripTrailing(), budget);
    }

    /** 按中英文关键词检索最相关的若干机制小节，严格控制在字符预算内。 */
    public String search(String query, int limit, int maxChars) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query is required for command=search");
        }
        int topK = Math.max(1, Math.min(limit <= 0 ? DEFAULT_LIMIT : limit, 6));
        int budget = clampBudget(maxChars);

        List<String> terms = expandTerms(query);
        if (terms.isEmpty()) {
            throw new IllegalArgumentException("query contains no searchable terms");
        }

        List<Scored> scored = new ArrayList<>();
        for (Section s : allSections) {
            int score = scoreSection(s, terms);
            if (score > 0) {
                scored.add(new Scored(s, score));
            }
        }
        scored.sort(Comparator.comparingInt(Scored::score).reversed()
                .thenComparing(sc -> sc.section().topicId()));

        if (scored.isEmpty()) {
            return "未命中与「" + query.strip() + "」直接匹配的机制条目。可换更简短的关键词重试，或先调用 WikiSearch(command=\"list\") 查看全部 14 个专题。";
        }

        int shown = Math.min(topK, scored.size());
        StringBuilder sb = new StringBuilder();
        sb.append("知识库检索「").append(query.strip()).append("」：共命中 ").append(scored.size())
                .append(" 节，展示最相关前 ").append(shown).append(" 节：\n\n");

        int perSectionBudget = Math.max(350, (budget - sb.length() - 120) / shown);
        for (int i = 0; i < shown; i++) {
            Section s = scored.get(i).section();
            sb.append("### [").append(s.topicId()).append("] ").append(s.heading()).append("\n");
            sb.append(truncateAtLine(s.body(), perSectionBudget)).append("\n\n");
        }
        if (scored.size() > shown) {
            sb.append("（还有 ").append(scored.size() - shown)
                    .append(" 条相关小节未展开；可缩小关键词或调用 command=\"topic\" 查看完整专题摘要）");
        }
        return truncateAtLine(sb.toString().stripTrailing(), budget);
    }

    private record Scored(Section section, int score) {}

    private Topic resolveTopic(String q) {
        if (byId.containsKey(q)) {
            return byId.get(q);
        }
        String low = q.toLowerCase(Locale.ROOT);
        for (Topic t : topics) {
            if (t.id().toLowerCase(Locale.ROOT).contains(low) || t.title().toLowerCase(Locale.ROOT).contains(low)) {
                return t;
            }
            for (String kw : t.keywords()) {
                if (kw.toLowerCase(Locale.ROOT).equals(low) || kw.toLowerCase(Locale.ROOT).contains(low)) {
                    return t;
                }
            }
        }
        return null;
    }

    private int scoreSection(Section s, List<String> terms) {
        int score = 0;
        int matchedTerms = 0;
        Topic topic = byId.get(s.topicId());
        String topicLow = topic == null ? "" : (topic.id() + " " + topic.title() + " " + String.join(" ", topic.keywords())).toLowerCase(Locale.ROOT);

        for (String term : terms) {
            boolean hit = false;
            if (s.lowerHeading().contains(term)) {
                score += 40;
                hit = true;
            }
            if (topicLow.contains(term)) {
                score += 12;
                hit = true;
            }
            int bodyHits = countOccurrences(s.lowerBody(), term, 5);
            if (bodyHits > 0) {
                score += 10 + bodyHits * 4;
                hit = true;
            }
            if (hit) {
                matchedTerms++;
            }
        }
        if (matchedTerms == 0) {
            return 0;
        }
        // 多关键词共同命中显著加权，避免单字泛命中压过精准条目
        score += matchedTerms * matchedTerms * 12;
        // "来源汇总" 与 "待核实" 降权，优先把真正能直接行动的规则表和常见错误排在前面
        if (s.heading().contains("来源汇总") || s.heading().contains("待核实")) {
            score = Math.max(1, score / 4);
        } else if (s.heading().contains("常见错误") || s.heading().contains("摘要")) {
            score += 6;
        }
        return score;
    }

    private static int countOccurrences(String haystack, String needle, int cap) {
        int count = 0;
        int idx = 0;
        while (count < cap && (idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    private static List<String> expandTerms(String raw) {
        Set<String> out = new LinkedHashSet<>();
        String normalized = raw.toLowerCase(Locale.ROOT).trim();
        for (String piece : normalized.split("[\\s,，、/|+？?。！!：:()（）]+")) {
            if (piece.isEmpty()) {
                continue;
            }
            out.add(piece);
            // 英文/下划线词命中同义词表时补充中文关键词
            List<String> mapped = SYNONYMS.get(piece);
            if (mapped != null) {
                out.addAll(mapped);
            }
            // 对于较长的连续中文短语（如"钻石最富层"、"苦力怕伤害"），补充核心双字词与已知主题词以提高召回
            if (containsCjk(piece) && piece.length() >= 4) {
                for (var entry : SYNONYMS.values()) {
                    for (String zh : entry) {
                        if (piece.contains(zh)) {
                            out.add(zh);
                        }
                    }
                }
                for (int i = 0; i + 2 <= piece.length() && out.size() < 16; i += 2) {
                    out.add(piece.substring(i, i + 2));
                }
            }
        }
        return List.copyOf(out);
    }

    private static boolean containsCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            Character.UnicodeScript sc = Character.UnicodeScript.of(s.charAt(i));
            if (sc == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    private static int clampBudget(int maxChars) {
        if (maxChars <= 0) {
            return DEFAULT_MAX_CHARS;
        }
        return Math.max(500, Math.min(maxChars, 4000));
    }

    private static String truncateAtLine(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        String suffix = "\n...(已截断，缩小关键词可看更细)";
        int cut = Math.max(80, maxChars - suffix.length());
        int nl = text.lastIndexOf('\n', cut);
        if (nl > cut / 2) {
            cut = nl;
        }
        return text.substring(0, cut).stripTrailing() + suffix;
    }

    private static McWikiIndex loadFromClasspath() {
        String jsonText = readResource(MANIFEST);
        JsonElement parsed = JsonParser.parseString(jsonText);
        JsonArray arr = parsed.isJsonArray()
                ? parsed.getAsJsonArray()
                : parsed.getAsJsonObject().getAsJsonArray("topics");
        List<Topic> loaded = new ArrayList<>();
        for (JsonElement el : arr) {
            JsonObject obj = el.getAsJsonObject();
            String id = obj.get("id").getAsString();
            String file = obj.get("file").getAsString();
            String title = obj.get("title").getAsString();
            List<String> keywords = new ArrayList<>();
            JsonArray kwArr = obj.has("keywords") ? obj.getAsJsonArray("keywords")
                    : obj.has("aliases") ? obj.getAsJsonArray("aliases") : null;
            if (kwArr != null) {
                for (JsonElement k : kwArr) {
                    keywords.add(k.getAsString());
                }
            }
            String md = readResource(BASE + file);
            List<Section> sections = parseSections(id, title, md);
            loaded.add(new Topic(id, file, title, List.copyOf(keywords), sections));
        }
        return new McWikiIndex(loaded);
    }

    private static List<Section> parseSections(String topicId, String topicTitle, String md) {
        List<Section> out = new ArrayList<>();
        String currentHeading = topicTitle;
        StringBuilder currentBody = new StringBuilder();
        for (String line : md.split("\r?\n")) {
            if (line.startsWith("# ") && out.isEmpty() && currentBody.isEmpty()) {
                continue;
            }
            if (line.startsWith("## ")) {
                flushSection(out, topicId, topicTitle, currentHeading, currentBody);
                currentHeading = line.substring(3).strip();
                currentBody.setLength(0);
            } else {
                currentBody.append(line).append('\n');
            }
        }
        flushSection(out, topicId, topicTitle, currentHeading, currentBody);
        return List.copyOf(out);
    }

    private static void flushSection(List<Section> out, String topicId, String topicTitle,
                                     String heading, StringBuilder body) {
        String text = body.toString().strip();
        if (text.isEmpty()) {
            return;
        }
        out.add(new Section(topicId, topicTitle, heading, text,
                heading.toLowerCase(Locale.ROOT), text.toLowerCase(Locale.ROOT)));
    }

    private static String readResource(String path) {
        try (InputStream in = McWikiIndex.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled Minecraft knowledge resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read bundled Minecraft knowledge resource: " + path, e);
        }
    }
}
