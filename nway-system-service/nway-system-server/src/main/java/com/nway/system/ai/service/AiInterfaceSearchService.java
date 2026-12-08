package com.nway.system.ai.service;

import com.nway.system.ai.domain.AiFieldDef;
import com.nway.system.ai.domain.AiInterfaceConfig;
import com.nway.system.ai.domain.AiUserContext;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 接口检索：规则召回 + 大模型语义路由的两级检索。
 * <p>
 * 第一级用字段加权、IDF 与中文二元组做低成本召回；当最高分低于阈值时，
 * 说明词面匹配不可靠，再让大模型在「规则预筛后的候选接口」中做语义路由。
 * 模型只参与排序，结果仍要经过发布态与接口权限过滤，不直接执行任何操作。
 * <p>
 * 归一化、分词与基础评分复用 {@link AiSearchScorer}，与接口组共用。
 *
 * @author nway
 */
@Service
public class AiInterfaceSearchService {

    /** 规则检索最高分低于该值时，词面匹配已不可靠，触发大模型语义路由 */
    public static final double CONFIDENT_SCORE = 0.50;

    /** 低于该分值视为无关联，避免弱命中污染候选列表 */
    private static final double MIN_SCORE = 0.18;

    private static final int DEFAULT_TOP_K = 5;
    private static final int MAX_TOP_K = 10;
    private static final int MAX_OPTION_LABELS = 20;

    /**
     * 大模型路由的候选上限：先用规则排序预筛，避免把整个接口目录塞给模型。
     * 接口目录超过该值时，仅把词面最相关的候选交给模型做语义重排。
     */
    private static final int ROUTER_CANDIDATE_LIMIT = 30;

    /** 写操作动词：用于和接口 riskLevel 做动作对齐 */
    private static final List<String> WRITE_VERBS = List.of(
            "新增", "新建", "创建", "添加", "修改", "更新", "编辑",
            "删除", "移除", "提交", "发起", "上报", "审批", "通过", "驳回",
            "撤销", "启用", "停用", "导入");

    /** 读操作动词：用于和接口 riskLevel 做动作对齐 */
    private static final List<String> READ_VERBS = List.of(
            "查询", "查看", "获取", "列表", "名单", "详情", "明细", "统计", "导出", "搜索", "查找");

    private final AiInterfaceService interfaceService;
    private final AiPermissionService permissionService;
    private final AiIntentRouter intentRouter;

    public AiInterfaceSearchService(AiInterfaceService interfaceService,
                                    AiPermissionService permissionService,
                                    AiIntentRouter intentRouter) {
        this.interfaceService = interfaceService;
        this.permissionService = permissionService;
        this.intentRouter = intentRouter;
    }

    public record ScoredConfig(AiInterfaceConfig config, double score) {
    }

    public List<ScoredConfig> search(AiUserContext user, String query, String appCode, int topK) {
        int limit = clampTopK(topK);
        String text = StringUtils.trimToEmpty(query);
        if (text.isEmpty()) {
            return List.of();
        }
        if (text.length() > AiSearchScorer.MAX_QUERY_LENGTH) {
            text = text.substring(0, AiSearchScorer.MAX_QUERY_LENGTH);
        }
        List<AiInterfaceConfig> configs = allowedConfigs(user, appCode);
        if (configs.isEmpty()) {
            return List.of();
        }

        // 保留全部规则得分用于预筛；对外结果仍只保留达到最低分的候选
        List<ScoredConfig> ranked = rank(configs, AiSearchScorer.canonicalize(text));
        List<ScoredConfig> lexical = ranked.stream()
                .filter(scored -> scored.score() >= MIN_SCORE)
                .toList();
        double best = lexical.isEmpty() ? 0 : lexical.get(0).score();
        if (best >= CONFIDENT_SCORE) {
            return limit(lexical, limit);
        }

        // 词面召回不可靠：只把规则预筛出的 top N 交给模型语义重排，避免目录截断
        List<AiInterfaceConfig> routerCandidates = ranked.stream()
                .limit(ROUTER_CANDIDATE_LIMIT)
                .map(ScoredConfig::config)
                .toList();
        List<String> routed = intentRouter.route(user, text, routerCandidates, Math.max(limit, 3));
        if (routed.isEmpty()) {
            return limit(lexical, limit);
        }
        return merge(routed, lexical, configs, limit);
    }

    /**
     * 当前用户可见且已发布的候选接口：租户过滤 + appCode 过滤 + 接口级权限过滤。
     */
    private List<AiInterfaceConfig> allowedConfigs(AiUserContext user, String appCode) {
        List<AiInterfaceConfig> configs = interfaceService.getPublishedConfigs(
                user == null ? null : user.effectiveTenantCode());
        String app = StringUtils.trimToEmpty(appCode);
        List<AiInterfaceConfig> allowed = new ArrayList<>();
        for (AiInterfaceConfig config : configs) {
            if (!app.isEmpty() && !app.equalsIgnoreCase(StringUtils.trimToEmpty(config.getAppCode()))) {
                continue;
            }
            if (!permissionService.isInterfaceAllowed(user, config)) {
                continue;
            }
            allowed.add(config);
        }
        return allowed;
    }

    /**
     * 规则排序：基础分由共用评分器计算，再叠加动作对齐与精确命中加分。
     */
    private List<ScoredConfig> rank(List<AiInterfaceConfig> configs, String query) {
        AiSearchScorer.ParsedQuery parsed = AiSearchScorer.parse(query);
        if (parsed.grams().isEmpty() && parsed.phrases().isEmpty()) {
            return List.of();
        }
        List<Document> docs = new ArrayList<>(configs.size());
        for (AiInterfaceConfig config : configs) {
            docs.add(new Document(config));
        }
        double[] baseScores = AiSearchScorer.scoreAll(parsed, docs);
        Action action = action(parsed.text());
        List<ScoredConfig> scored = new ArrayList<>(docs.size());
        for (int i = 0; i < docs.size(); i++) {
            Document doc = docs.get(i);
            double score = baseScores[i];
            if (action.matches(doc.config)) {
                score += 0.05;
            }
            score = Math.max(score, doc.exactBoost(parsed));
            score = Math.min(1.0, score);
            // 保留包括弱命中在内的全部得分，供大模型路由前做候选预筛
            scored.add(new ScoredConfig(doc.config, score));
        }
        scored.sort(Comparator.comparingDouble(ScoredConfig::score).reversed());
        return scored;
    }

    /**
     * 模型路由结果置顶，再补充规则召回；模型返回的编码必须存在于已授权目录。
     */
    private List<ScoredConfig> merge(List<String> routedCodes, List<ScoredConfig> lexical,
                                     List<AiInterfaceConfig> configs, int limit) {
        Map<String, AiInterfaceConfig> byCode = new LinkedHashMap<>();
        for (AiInterfaceConfig config : configs) {
            byCode.put(config.getInterfaceCode(), config);
        }
        Map<String, Double> lexicalScores = new HashMap<>();
        for (ScoredConfig scored : lexical) {
            lexicalScores.put(scored.config().getInterfaceCode(), scored.score());
        }
        Map<String, ScoredConfig> merged = new LinkedHashMap<>();
        for (String code : routedCodes) {
            AiInterfaceConfig config = byCode.get(code);
            if (config == null) {
                continue;
            }
            merged.put(code, new ScoredConfig(config,
                    Math.max(0.90, lexicalScores.getOrDefault(code, 0.0))));
        }
        for (ScoredConfig scored : lexical) {
            merged.putIfAbsent(scored.config().getInterfaceCode(), scored);
        }
        return limit(new ArrayList<>(merged.values()), limit);
    }

    private static List<ScoredConfig> limit(List<ScoredConfig> scored, int limit) {
        return scored.stream().limit(limit).toList();
    }

    private static int clampTopK(int topK) {
        if (topK <= 0) {
            return DEFAULT_TOP_K;
        }
        return Math.min(topK, MAX_TOP_K);
    }

    // ==================== 动作对齐 ====================

    private static Action action(String canonical) {
        boolean write = containsAny(canonical, WRITE_VERBS);
        boolean read = containsAny(canonical, READ_VERBS);
        if (write && !read) {
            return Action.WRITE;
        }
        if (read && !write) {
            return Action.READ;
        }
        return Action.NONE;
    }

    private static boolean containsAny(String text, List<String> words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private enum Action {
        READ, WRITE, NONE;

        /** 动作与接口风险等级一致时给微弱加分，不做反向惩罚，避免误伤名词用法 */
        boolean matches(AiInterfaceConfig config) {
            return switch (this) {
                case READ -> !config.isWrite();
                case WRITE -> config.isWrite();
                case NONE -> false;
            };
        }
    }

    // ==================== 字段与分值 ====================

    private static final class Document implements AiSearchScorer.Doc {

        final AiInterfaceConfig config;
        final String code;
        final String name;
        final String description;
        final String keywords;
        final String labels;
        final String examples;
        final String path;
        final String appCode;
        final String blob;

        Document(AiInterfaceConfig config) {
            this.config = config;
            this.code = AiSearchScorer.canonicalize(config.getInterfaceCode());
            this.name = AiSearchScorer.canonicalize(config.getName());
            this.description = AiSearchScorer.canonicalize(config.getDescription());
            this.keywords = AiSearchScorer.canonicalize(config.getSearchKeywords());
            this.labels = AiSearchScorer.canonicalize(labels(config));
            this.examples = AiSearchScorer.canonicalize(StringUtils.join(config.getExamples(), " "));
            this.path = AiSearchScorer.canonicalize(config.getPath());
            this.appCode = AiSearchScorer.canonicalize(config.getAppCode());
            this.blob = String.join(" ", code, name, description, keywords,
                    labels, examples, path, appCode);
        }

        @Override
        public double termWeight(String term) {
            double weight = 0;
            if (name.contains(term)) {
                weight += 6;
            }
            if (keywords.contains(term)) {
                weight += 4;
            }
            if (code.contains(term)) {
                weight += 3;
            }
            if (description.contains(term)) {
                weight += 2;
            }
            if (labels.contains(term)) {
                weight += 1.5;
            }
            if (examples.contains(term)) {
                weight += 1.2;
            }
            if (path.contains(term) || appCode.contains(term)) {
                weight += 0.8;
            }
            if (weight == 0 && blob.contains(term)) {
                weight += 0.3;
            }
            return weight;
        }

        @Override
        public double phraseWeight(String phrase) {
            if (name.contains(phrase)) {
                return 5;
            }
            if (keywords.contains(phrase)) {
                return 3.5;
            }
            if (description.contains(phrase)) {
                return 2.5;
            }
            if (labels.contains(phrase)) {
                return 1.5;
            }
            if (blob.contains(phrase)) {
                return 0.8;
            }
            return 0;
        }

        double exactBoost(AiSearchScorer.ParsedQuery query) {
            if (code.equals(query.text()) || name.equals(query.text())) {
                return 1.0;
            }
            if (query.cleaned().length() >= 3 && name.contains(query.cleaned())) {
                return 0.95;
            }
            if (query.cleaned().length() >= 3 && keywords.contains(query.cleaned())) {
                return 0.90;
            }
            if (query.text().length() >= 3 && name.contains(query.text())) {
                return 0.90;
            }
            if (query.cleaned().length() >= 3 && description.contains(query.cleaned())) {
                return 0.82;
            }
            if (query.text().length() >= 3 && keywords.contains(query.text())) {
                return 0.85;
            }
            if (query.text().length() >= 3 && description.contains(query.text())) {
                return 0.75;
            }
            if (query.text().length() >= 3 && blob.contains(query.text())) {
                return 0.65;
            }
            return 0;
        }
    }

    private static String labels(AiInterfaceConfig config) {
        StringBuilder sb = new StringBuilder();
        appendFields(sb, config.getInputSchema());
        return sb.toString();
    }

    private static void appendFields(StringBuilder sb, List<AiFieldDef> fields) {
        if (fields == null) {
            return;
        }
        for (AiFieldDef field : fields) {
            if (StringUtils.isNotBlank(field.getLabel())) {
                sb.append(field.getLabel()).append(' ');
            }
            if (StringUtils.isNotBlank(field.getDescription())) {
                sb.append(field.getDescription()).append(' ');
            }
            if (field.getOptions() != null) {
                int shown = 0;
                for (AiFieldDef.AiOption option : field.getOptions()) {
                    if (shown++ >= MAX_OPTION_LABELS) {
                        break;
                    }
                    if (option != null && StringUtils.isNotBlank(option.getLabel())) {
                        sb.append(option.getLabel()).append(' ');
                    }
                }
            }
            appendFields(sb, field.getProperties());
        }
    }
}
