package com.nway.system.configcenter.web.model;

import java.util.List;

/**
 * 从环境导入结果。
 *
 * @param inserted    新增覆盖数
 * @param updated     强制覆盖更新数
 * @param skipped     跳过数
 * @param skippedKeys 跳过 key 列表（JWT 密钥、敏感项、已有覆盖等）
 * @author nway
 */
public record ConfigImportResult(int inserted, int updated, int skipped, List<String> skippedKeys) {
}
