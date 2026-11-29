package com.nway.system.authorization.service.resource;

import org.springframework.util.AntPathMatcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 接口资源清单（启动时由 {@link ResourceManifestProvider} 构建）。
 * <p>
 * 每一项描述「一个 Controller 映射模板 + HTTP 方法」需要哪个资源以及可选的动作集合；
 * 同一路径的 GET/POST 可以要求不同动作（如 GET→view、POST→create/edit）。
 */
public final class ResourceManifest {

    /** 声明来源：注解 / 历史 URL 映射 / 登录态通用接口 / 未覆盖 */
    public enum Source {
        ANNOTATION, LEGACY, PUBLIC, UNCOVERED
    }

    /**
     * @param pattern      映射模板（如 /data/get/{formName}）
     * @param appCode      资源所属应用
     * @param resourceCode 资源标识；未覆盖时为 null
     * @param actions      可接受的动作集合（命中任一即放行）；空集合表示 fail-closed
     * @param source       声明来源
     * @param methods      适用的 HTTP 方法集合；{@code *} 表示任意方法
     */
    public record Entry(String pattern, String appCode, String resourceCode,
                        List<String> actions, Source source, Set<String> methods) {

        /** 兼容旧构造：默认任意方法。 */
        public Entry(String pattern, String appCode, String resourceCode,
                     List<String> actions, Source source) {
            this(pattern, appCode, resourceCode, actions, source, Set.of("*"));
        }

        public boolean covered() {
            return source != Source.UNCOVERED && resourceCode != null;
        }

        /** 方法匹配：精确方法 → 通配 → HEAD 回退 GET。 */
        public boolean matchesMethod(String httpMethod) {
            if (methods == null || methods.isEmpty() || methods.contains("*")) {
                return true;
            }
            if (httpMethod == null || httpMethod.isBlank()) {
                return true;
            }
            String method = httpMethod.toUpperCase(Locale.ROOT);
            if (methods.contains(method)) {
                return true;
            }
            return "HEAD".equals(method) && methods.contains("GET");
        }
    }

    private final List<Entry> entries;
    private final Map<String, Entry> exact;
    private final List<PatternEntry> patterns;
    private final AntPathMatcher matcher = new AntPathMatcher();

    private record PatternEntry(String pattern, Entry entry) {
    }

    public ResourceManifest(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        Map<String, Entry> exactMap = new LinkedHashMap<>();
        List<PatternEntry> patternList = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.pattern().contains("{") || entry.pattern().contains("*")) {
                patternList.add(new PatternEntry(entry.pattern(), entry));
            } else {
                Set<String> methods = entry.methods() == null || entry.methods().isEmpty()
                        ? Set.of("*") : entry.methods();
                for (String method : methods) {
                    exactMap.put(method.toUpperCase(Locale.ROOT) + " " + entry.pattern(), entry);
                }
            }
        }
        this.exact = Map.copyOf(exactMap);
        this.patterns = List.copyOf(patternList);
    }

    /** 按请求路径解析资源（不区分方法）。 */
    public Optional<Entry> resolve(String servletPath) {
        return resolve(servletPath, null);
    }

    /** 按请求路径 + HTTP 方法解析资源；无匹配返回 empty（调用方按 fail-closed 拒绝）。 */
    public Optional<Entry> resolve(String servletPath, String httpMethod) {
        String method = httpMethod == null || httpMethod.isBlank()
                ? null : httpMethod.toUpperCase(Locale.ROOT);
        if (method != null) {
            Entry direct = exact.get(method + " " + servletPath);
            if (direct != null) {
                return Optional.of(direct);
            }
        }
        Entry wildcard = exact.get("* " + servletPath);
        if (wildcard != null) {
            return Optional.of(wildcard);
        }
        if ("HEAD".equals(method)) {
            Entry fallback = exact.get("GET " + servletPath);
            if (fallback != null) {
                return Optional.of(fallback);
            }
        }
        // 未指定方法（兼容旧调用）：匹配该路径任意已声明方法的条目
        if (method == null) {
            for (Entry candidate : exact.values()) {
                if (candidate.pattern().equals(servletPath)) {
                    return Optional.of(candidate);
                }
            }
        }
        for (PatternEntry pattern : patterns) {
            if (!pattern.entry().matchesMethod(method)) {
                continue;
            }
            if (matcher.match(pattern.pattern(), servletPath)) {
                return Optional.of(pattern.entry());
            }
        }
        return Optional.empty();
    }

    public List<Entry> entries() {
        return entries;
    }

    /**
     * 去重后的条目：同一 app+resource+actions 只保留一次，避免按方法拆分后覆盖率统计膨胀。
     */
    public List<Entry> distinctEntries() {
        Map<String, Entry> distinct = new LinkedHashMap<>();
        for (Entry entry : entries) {
            String key = entry.appCode() + "|" + entry.resourceCode() + "|"
                    + entry.actions() + "|" + entry.source();
            distinct.putIfAbsent(key, entry);
        }
        return List.copyOf(new LinkedHashSet<>(distinct.values()));
    }

    public long count(Source source) {
        return distinctEntries().stream().filter(e -> e.source() == source).count();
    }

    /** 注解声明覆盖率（已注解 / 需要授权的映射总数）。 */
    public double annotationCoverage() {
        List<Entry> distinct = distinctEntries();
        long declared = distinct.stream().filter(e -> e.source() != Source.PUBLIC).count();
        if (declared == 0) {
            return 1.0;
        }
        return (double) count(Source.ANNOTATION) / declared;
    }
}
