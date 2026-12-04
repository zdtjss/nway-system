package com.nway.system.configcenter.web.model;

/**
 * 从环境导入请求。
 *
 * @param force 是否覆盖已有 DB 覆盖值并包含非 JWT 敏感项
 * @author nway
 */
public record ConfigImportRequest(boolean force) {
}
