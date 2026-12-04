package com.nway.system.configcenter;

import com.nway.spring.jdbc.annotation.Column;
import com.nway.spring.jdbc.annotation.Table;
import com.nway.spring.jdbc.annotation.enums.ColumnType;
import com.nway.spring.jdbc.sql.fill.StringIdStrategy;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 运行期配置覆盖项（{@code sys_config_item}）。
 * <p>
 * 不继承 BaseEntity、不加 tenant_code / is_deleted，避免 ORM 自动追加租户与逻辑删除条件；
 * 只存覆盖值，未配置时回退 Environment 与 {@link ConfigKeyRegistry} 默认值。
 *
 * @author nway
 */
@Data
@Table("sys_config_item")
public class SysConfigItem {

    @Column(type = ColumnType.ID, fillStrategy = StringIdStrategy.class)
    private String id;

    private String configKey;

    /** 覆盖值；敏感项为 AES-GCM 密文（v1: 前缀） */
    private String configValue;

    private String valueType;

    private String configGroup;

    private String configName;

    private String remark;

    @Column(name = "is_sensitive")
    private Boolean sensitive;

    @Column(name = "is_editable")
    private Boolean editable;

    private String status;

    private String source;

    private Long version;

    private String creatorId;

    private String creatorName;

    private LocalDateTime createTime;

    private String modifierId;

    private String modifierName;

    private LocalDateTime modifiedTime;
}
