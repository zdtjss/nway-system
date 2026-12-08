package com.nway.system.ai.service;

import com.nway.system.ai.domain.AiGroupStep;
import com.nway.system.ai.domain.AiInterfaceConfig;
import com.nway.system.ai.domain.AiInterfaceGroupConfig;
import com.nway.system.ai.domain.AiUserContext;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 接口组检索：组名称/描述/关键词/示例 + 主目标接口信息，支撑接口只做低权重。
 * <p>
 * v1 不走大模型语义路由，避免额外延迟；组和接口候选同时返回，由模型决定是否按组执行。
 *
 * @author nway
 */
@Service
public class AiInterfaceGroupSearchService {

    /** 组最低分：低于该值视为无关联，避免组抢占简单查询 */
    public static final double MIN_GROUP_SCORE = 0.30;

    /** 每次最多返回的组数量 */
    public static final int MAX_GROUPS = 3;

    private static final int EXACT_BOOST_CAP = 1;

    private final AiInterfaceGroupService groupService;
    private final AiInterfaceService interfaceService;
    private final AiPermissionService permissionService;

    public AiInterfaceGroupSearchService(AiInterfaceGroupService groupService,
                                         AiInterfaceService interfaceService,
                                         AiPermissionService permissionService) {
        this.groupService = groupService;
        this.interfaceService = interfaceService;
        this.permissionService = permissionService;
    }

    public record ScoredGroup(AiInterfaceGroupConfig group, double score, List<String> matchedExamples) {
    }

    /**
     * 当前用户可见的已发布组（继承主目标接口权限由调用方判定）。
     */
    public AiInterfaceGroupConfig getPublished(AiUserContext user, String groupCode) {
        if (user == null) {
            return null;
        }
        return groupService.getPublishedByCode(user.effectiveTenantCode(), groupCode);
    }

    /**
     * 检索当前用户可见的业务能力组：组可见性继承主目标接口权限。
     */
    public List<ScoredGroup> search(AiUserContext user, String query, String appCode, int limit) {
        String text = StringUtils.trimToEmpty(query);
        if (text.isEmpty() || user == null) {
            return List.of();
        }
        if (text.length() > AiSearchScorer.MAX_QUERY_LENGTH) {
            text = text.substring(0, AiSearchScorer.MAX_QUERY_LENGTH);
        }
        String tenant = user.effectiveTenantCode();
        List<AiInterfaceConfig> interfaces = interfaceService.getPublishedConfigs(tenant);
        Map<String, AiInterfaceConfig> interfaceByCode = new LinkedHashMap<>();
        for (AiInterfaceConfig config : interfaces) {
            interfaceByCode.put(config.getInterfaceCode(), config);
        }
        String app = StringUtils.trimToEmpty(appCode);
        List<GroupDoc> docs = new ArrayList<>();
        for (AiInterfaceGroupConfig group : groupService.getPublishedConfigs(tenant)) {
            if (!app.isEmpty() && !app.equalsIgnoreCase(StringUtils.trimToEmpty(group.getAppCode()))) {
                continue;
            }
            AiInterfaceConfig target = interfaceByCode.get(group.getTargetInterfaceCode());
            if (target == null || !permissionService.isInterfaceAllowed(user, target)) {
                continue;
            }
            docs.add(new GroupDoc(group, target, interfaceByCode));
        }
        if (docs.isEmpty()) {
            return List.of();
        }
        String canonical = AiSearchScorer.canonicalize(text);
        AiSearchScorer.ParsedQuery parsed = AiSearchScorer.parse(canonical);
        double[] baseScores = AiSearchScorer.scoreAll(parsed, docs);
        List<ScoredGroup> scored = new ArrayList<>();
        for (int i = 0; i < docs.size(); i++) {
            GroupDoc doc = docs.get(i);
            double score = Math.max(baseScores[i], doc.exactBoost(parsed));
            score = Math.min(1.0, score);
            if (score >= MIN_GROUP_SCORE) {
                scored.add(new ScoredGroup(doc.group, score, doc.matchedExamples(canonical)));
            }
        }
        scored.sort(Comparator.comparingDouble(ScoredGroup::score).reversed());
        int size = limit <= 0 ? MAX_GROUPS : Math.min(limit, MAX_GROUPS);
        return scored.stream().limit(size).toList();
    }

    /**
     * 组摘要：用于 search_interfaces 的 groups 数组。
     */
    public Map<String, Object> describe(AiUserContext user, AiInterfaceGroupConfig group,
                                        double score, List<String> matchedExamples) {
        AiInterfaceConfig target = user == null ? null
                : interfaceService.getPublishedByCode(user.effectiveTenantCode(), group.getTargetInterfaceCode());
        int writeCount = 0;
        List<Map<String, Object>> steps = new ArrayList<>();
        if (user != null && group.getSteps() != null) {
            for (AiGroupStep step : group.getSteps()) {
                AiInterfaceConfig member = interfaceService.getPublishedByCode(
                        user.effectiveTenantCode(), step.getInterfaceCode());
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("stepNo", step.getStepNo());
                node.put("interfaceCode", step.getInterfaceCode());
                node.put("name", member == null ? step.getInterfaceCode() : member.getName());
                node.put("role", step.getRole());
                boolean write = member != null && member.isWrite();
                node.put("write", write);
                if (write) {
                    writeCount++;
                }
                steps.add(node);
            }
        }
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("groupCode", group.getGroupCode());
        node.put("name", group.getName());
        node.put("description", group.getDescription());
        node.put("targetInterfaceCode", group.getTargetInterfaceCode());
        node.put("targetInterfaceName", target == null ? null : target.getName());
        node.put("riskLevel", target == null ? "READ" : target.getRiskLevel());
        node.put("stepCount", group.getSteps() == null ? 0 : group.getSteps().size());
        node.put("writeCount", writeCount);
        if (!steps.isEmpty()) {
            node.put("steps", steps);
        }
        if (score > 0) {
            node.put("score", Math.round(score * 100) / 100.0);
        }
        if (matchedExamples != null && !matchedExamples.isEmpty()) {
            node.put("matchedExamples", matchedExamples);
        }
        return node;
    }

    /**
     * 组文档：组级文本权重最高，主目标次之，支撑接口只做低权重。
     */
    private static final class GroupDoc implements AiSearchScorer.Doc {

        final AiInterfaceGroupConfig group;
        final String code;
        final String name;
        final String description;
        final String keywords;
        final String examples;
        final String targetName;
        final String targetDescription;
        final String targetKeywords;
        final String stepNames;
        final String blob;

        GroupDoc(AiInterfaceGroupConfig group, AiInterfaceConfig target,
                 Map<String, AiInterfaceConfig> interfaceByCode) {
            this.group = group;
            this.code = AiSearchScorer.canonicalize(group.getGroupCode());
            this.name = AiSearchScorer.canonicalize(group.getName());
            this.description = AiSearchScorer.canonicalize(group.getDescription());
            this.keywords = AiSearchScorer.canonicalize(group.getSearchKeywords());
            this.examples = AiSearchScorer.canonicalize(StringUtils.join(group.getExamples(), " "));
            this.targetName = AiSearchScorer.canonicalize(target.getName());
            this.targetDescription = AiSearchScorer.canonicalize(target.getDescription());
            this.targetKeywords = AiSearchScorer.canonicalize(target.getSearchKeywords());
            StringBuilder names = new StringBuilder();
            for (AiGroupStep step : group.getSteps() == null ? List.<AiGroupStep>of() : group.getSteps()) {
                AiInterfaceConfig member = interfaceByCode.get(step.getInterfaceCode());
                if (member != null && StringUtils.isNotBlank(member.getName())) {
                    names.append(AiSearchScorer.canonicalize(member.getName())).append(' ');
                }
            }
            this.stepNames = names.toString();
            this.blob = String.join(" ", code, name, description, keywords, examples,
                    targetName, targetDescription, targetKeywords, stepNames);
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
            if (description.contains(term)) {
                weight += 3;
            }
            if (examples.contains(term)) {
                weight += 2.5;
            }
            if (targetName.contains(term)) {
                weight += 2;
            }
            if (targetKeywords.contains(term)) {
                weight += 1.5;
            }
            if (targetDescription.contains(term)) {
                weight += 1.2;
            }
            if (stepNames.contains(term)) {
                weight += 0.6;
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
                return 3;
            }
            if (examples.contains(phrase)) {
                return 2.5;
            }
            if (targetName.contains(phrase)) {
                return 2;
            }
            if (blob.contains(phrase)) {
                return 0.8;
            }
            return 0;
        }

        double exactBoost(AiSearchScorer.ParsedQuery query) {
            if (code.equals(query.text()) || name.equals(query.text())) {
                return EXACT_BOOST_CAP;
            }
            if (query.cleaned().length() >= 3 && name.contains(query.cleaned())) {
                return 0.95;
            }
            if (query.cleaned().length() >= 3 && keywords.contains(query.cleaned())) {
                return 0.9;
            }
            if (query.text().length() >= 3 && name.contains(query.text())) {
                return 0.9;
            }
            if (query.cleaned().length() >= 3 && description.contains(query.cleaned())) {
                return 0.82;
            }
            return 0;
        }

        List<String> matchedExamples(String canonicalQuery) {
            List<String> matched = new ArrayList<>();
            if (group.getExamples() == null) {
                return matched;
            }
            for (String example : group.getExamples()) {
                String canonicalExample = AiSearchScorer.canonicalize(example);
                if (canonicalExample.length() >= 2 && (canonicalQuery.contains(canonicalExample)
                        || canonicalExample.contains(canonicalQuery))) {
                    matched.add(example);
                    if (matched.size() >= 3) {
                        break;
                    }
                }
            }
            return matched;
        }
    }
}
