package com.nway.system.ai.service;

import org.apache.commons.lang3.StringUtils;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 可复用文本检索评分器：归一化、分词、IDF 与短语加权。
 * <p>
 * 接口、业务能力组共用同一套评分逻辑，仅字段权重不同；
 * 调用方负责加载候选文档、做业务过滤与阈值判断。
 *
 * @author nway
 */
public final class AiSearchScorer {

    public static final int MAX_QUERY_LENGTH = 200;

    /** 检索文档：由调用方按字段提供加权命中分值 */
    public interface Doc {

        double termWeight(String term);

        double phraseWeight(String phrase);
    }

    public record ParsedQuery(String text, String cleaned, List<String> grams,
                              List<String> phrases, List<String> terms) {
    }

    /**
     * 中文近义词归一化：用户口语与元数据用词常常不同（员工/人员/用户），
     * 统一到同一说法后再匹配。映射值不能同时作为键，避免替换链。
     */
    private static final Map<String, String> SYNONYMS = synonyms();

    /** 英文别名按词边界替换，避免 user/list 等短词破坏其他英文单词 */
    private static final Map<String, Pattern> ASCII_SYNONYM_PATTERNS = asciiSynonymPatterns();

    /** 问句前缀：只从片段开头剥离，避免「申请」「信息中心」这类词被误伤 */
    private static final List<String> PREFIX_NOISE = sortedNoise(
            "查一下", "查一查", "查询", "查看", "查找", "搜索", "检索", "获取", "得到",
            "列出", "显示", "展示", "看一下", "看看", "帮我", "帮忙", "麻烦", "给我",
            "我要", "我想", "需要", "想要", "请帮我", "请帮忙", "系统中", "系统", "平台",
            "所有", "全部", "相关", "有哪些", "有什么");

    /** 问句后缀：只从片段结尾剥离 */
    private static final List<String> SUFFIX_NOISE = sortedNoise(
            "相关信息", "一下", "一些", "相关", "信息", "数据",
            "怎么样", "有哪些", "是什么", "是多少", "有什么", "吗", "呢", "吧");

    private static final Pattern SEPARATORS =
            Pattern.compile("[\\s,，。；;：:、/\\\\|（）()\\[\\]{}]+");

    /** 连续中文按字取二元组，连续英文/数字整体作为一个词 */
    private static final Pattern SEGMENTS = Pattern.compile("[\\u4e00-\\u9fff]+|[a-z0-9_]+");

    private AiSearchScorer() {
    }

    public static ParsedQuery parse(String canonical) {
        String text = StringUtils.defaultString(canonical);
        String cleaned = clean(text);
        List<String> grams = grams(cleaned);
        List<String> phrases = phrases(cleaned);
        LinkedHashSet<String> terms = new LinkedHashSet<>(grams);
        terms.addAll(phrases);
        return new ParsedQuery(text, cleaned, grams, phrases, new ArrayList<>(terms));
    }

    /**
     * 对全部文档打分：IDF 降低“列表/信息”等高频词权重，字段权重体现名称/关键词的优先级，
     * 二元组覆盖率保证只命中一个泛词的文档不会排到前面。
     */
    public static double[] scoreAll(ParsedQuery parsed, List<? extends Doc> docs) {
        if (parsed == null || docs == null || docs.isEmpty()) {
            return new double[0];
        }
        Map<String, Integer> documentFrequency = new HashMap<>();
        for (String term : parsed.terms()) {
            int count = 0;
            for (Doc doc : docs) {
                if (doc.termWeight(term) > 0) {
                    count++;
                }
            }
            documentFrequency.put(term, count);
        }
        int total = docs.size();
        double[] scores = new double[docs.size()];
        for (int i = 0; i < docs.size(); i++) {
            Doc doc = docs.get(i);
            double raw = 0;
            int matched = 0;
            for (String gram : parsed.grams()) {
                double hit = doc.termWeight(gram);
                if (hit > 0) {
                    matched++;
                    raw += idf(gram, total, documentFrequency) * hit;
                }
            }
            double phraseRaw = 0;
            for (String phrase : parsed.phrases()) {
                double hit = doc.phraseWeight(phrase);
                if (hit > 0) {
                    phraseRaw = Math.max(phraseRaw, idf(phrase, total, documentFrequency) * hit);
                }
            }
            double coverage = parsed.grams().isEmpty()
                    ? 0 : (double) matched / parsed.grams().size();
            double termScore = 1 - Math.exp(-raw / 12.0);
            double phraseScore = 1 - Math.exp(-phraseRaw / 8.0);
            scores[i] = 0.55 * termScore + 0.30 * coverage + 0.15 * phraseScore;
        }
        return scores;
    }

    private static double idf(String term, int total, Map<String, Integer> documentFrequency) {
        int df = documentFrequency.getOrDefault(term, 0);
        return Math.log(1 + (total - df + 0.5) / (df + 0.5));
    }

    /**
     * 去掉问句前后缀噪声，保留业务名词。例如「查询人员列表信息」→「人员列表」。
     */
    public static String clean(String canonical) {
        List<String> parts = new ArrayList<>();
        for (String segment : SEPARATORS.split(canonical)) {
            String value = stripNoise(segment);
            if (value.length() >= 2) {
                parts.add(value);
            }
        }
        return String.join(" ", parts);
    }

    private static String stripNoise(String segment) {
        String value = segment.trim();
        boolean changed = true;
        while (changed && value.length() > 1) {
            changed = false;
            for (String noise : PREFIX_NOISE) {
                if (value.startsWith(noise) && value.length() > noise.length()) {
                    value = value.substring(noise.length());
                    changed = true;
                    break;
                }
            }
            if (changed) {
                continue;
            }
            for (String noise : SUFFIX_NOISE) {
                if (value.endsWith(noise) && value.length() > noise.length()) {
                    value = value.substring(0, value.length() - noise.length());
                    changed = true;
                    break;
                }
            }
        }
        return value.trim();
    }

    private static List<String> grams(String text) {
        LinkedHashSet<String> grams = new LinkedHashSet<>();
        Matcher matcher = SEGMENTS.matcher(text);
        while (matcher.find()) {
            String segment = matcher.group();
            if (segment.length() < 2) {
                continue;
            }
            if (isAscii(segment)) {
                grams.add(segment);
                continue;
            }
            for (int i = 0; i + 2 <= segment.length(); i++) {
                grams.add(segment.substring(i, i + 2));
            }
        }
        return new ArrayList<>(grams);
    }

    /**
     * 短语用于精确子串加分：整段中文 + 长中文片段的 4 字窗口，
     * 使「nway人员列表」「华南区的人员列表」都能命中名称中的「人员列表」。
     */
    private static List<String> phrases(String cleaned) {
        LinkedHashSet<String> phrases = new LinkedHashSet<>();
        for (String segment : SEPARATORS.split(cleaned)) {
            Matcher matcher = SEGMENTS.matcher(segment);
            while (matcher.find()) {
                String part = matcher.group();
                if (part.length() < 2 || isAscii(part)) {
                    continue;
                }
                phrases.add(part);
                if (part.length() > 4) {
                    for (int i = 0; i + 4 <= part.length(); i++) {
                        phrases.add(part.substring(i, i + 4));
                    }
                }
            }
        }
        return new ArrayList<>(phrases);
    }

    // ==================== 文本归一化 ====================

    public static String canonicalize(String text) {
        String value = Normalizer.normalize(StringUtils.defaultString(text), Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : SYNONYMS.entrySet()) {
            if (isAscii(entry.getKey())) {
                value = ASCII_SYNONYM_PATTERNS.get(entry.getKey()).matcher(value)
                        .replaceAll(entry.getValue());
            } else {
                value = value.replace(entry.getKey(), entry.getValue());
            }
        }
        return value.trim();
    }

    private static Map<String, Pattern> asciiSynonymPatterns() {
        Map<String, Pattern> patterns = new HashMap<>();
        for (String key : SYNONYMS.keySet()) {
            if (isAscii(key)) {
                patterns.put(key, Pattern.compile(
                        "(?<![a-z0-9])" + Pattern.quote(key) + "(?![a-z0-9])"));
            }
        }
        return Collections.unmodifiableMap(patterns);
    }

    private static boolean isAscii(String text) {
        return text.chars().allMatch(ch -> ch < 128);
    }

    private static Map<String, String> synonyms() {
        Map<String, String> map = new LinkedHashMap<>();
        putAll(map, "人员", "员工", "职工", "职员", "成员", "用户",
                "employee", "employees", "staff", "personnel", "user", "users", "member", "members");
        putAll(map, "列表", "名单", "清单", "名录", "list", "lists");
        putAll(map, "查询", "获取", "查看", "查找", "搜索", "检索", "列出", "显示", "展示",
                "query", "search", "find", "fetch");
        putAll(map, "待办", "todo", "task", "tasks", "pending", "backlog");
        putAll(map, "审批", "approval", "approvals", "approve");
        putAll(map, "我的", "my", "mine");
        putAll(map, "新增", "新建", "创建", "添加", "create", "add");
        putAll(map, "修改", "更新", "编辑", "update", "edit");
        putAll(map, "删除", "移除", "delete", "remove");
        putAll(map, "提交", "发起", "上报", "submit");
        return Collections.unmodifiableMap(map);
    }

    private static void putAll(Map<String, String> map, String canonical, String... aliases) {
        for (String alias : aliases) {
            map.put(alias, canonical);
        }
    }

    private static List<String> sortedNoise(String... words) {
        List<String> list = new ArrayList<>(List.of(words));
        list.sort(Comparator.comparingInt(String::length).reversed());
        return list;
    }
}
