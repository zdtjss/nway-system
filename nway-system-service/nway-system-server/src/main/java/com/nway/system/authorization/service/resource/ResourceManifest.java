package com.nway.system.authorization.service.resource;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 接口资源清单（启动时由 {@link ResourceManifestProvider} 构建）。
 * <p>
 * 每一项描述「一个 Controller 映射模板 + HTTP 方法」需要哪个资源以及动作集合；
 * 清单只用于启动期报表与校验，运行期鉴权直接读取注解，不再按 URL 重新匹配。
 */
public final class ResourceManifest {

    /** 声明来源：注解 / 登录态通用接口 / 未覆盖 */
    public enum Source {
        ANNOTATION, PUBLIC, UNCOVERED
    }

    /**
     * @param pattern      映射模板（如 /data/get/{formName}）
     * @param appCode      资源所属应用
     * @param resourceCode 资源标识；未覆盖时为 null
     * @param actions      所需动作（命中任一即放行）；空集合表示未声明动作
     * @param source       声明来源
     * @param methods      适用的 HTTP 方法集合；{@code *} 表示任意方法
     */
    public record Entry(String pattern, String appCode, String resourceCode,
                        List<String> actions, Source source, Set<String> methods) {

        public boolean covered() {
            return source == Source.ANNOTATION && resourceCode != null;
        }
    }

    private final List<Entry> entries;

    public ResourceManifest(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    public List<Entry> entries() {
        return entries;
    }

    /**
     * 去重后的条目：同一 pattern + app + resource + actions 只保留一次，避免按方法拆分后统计膨胀。
     */
    public List<Entry> distinctEntries() {
        Map<String, Entry> distinct = new LinkedHashMap<>();
        for (Entry entry : entries) {
            String key = entry.pattern() + "|" + entry.appCode() + "|" + entry.resourceCode() + "|"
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
