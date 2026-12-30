package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.annotation.Column;
import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 显式 Lambda 列解析：@Column(name)、驼峰转下划线、继承字段（按实体 Class 解析）。
 */
class DataPermissionTest {

    @Table("test_perm_entity")
    static class Sample extends BaseEntity {
        @Column(name = "custom_dept_col")
        private String deptId;
        private String ownerEmployeeId;

        public String getDeptId() {
            return deptId;
        }

        public String getOwnerEmployeeId() {
            return ownerEmployeeId;
        }
    }

    @Test
    @DisplayName("优先读取 @Column(name)")
    void resolvesExplicitColumnName() {
        DataPermission<Sample> mapping = DataPermission.of(Sample.class).dept(Sample::getDeptId);
        assertThat(mapping.deptColumnName()).isEqualTo("custom_dept_col");
    }

    @Test
    @DisplayName("未标注列名时驼峰转下划线")
    void resolvesCamelCaseToUnderscore() {
        DataPermission<Sample> mapping = DataPermission.of(Sample.class).owner(Sample::getOwnerEmployeeId);
        assertThat(mapping.ownerColumnName()).isEqualTo("owner_employee_id");
    }

    @Test
    @DisplayName("继承字段按实体 Class 重载正确解析")
    void resolvesInheritedFieldWithEntityClass() {
        DataPermission<Sample> mapping = DataPermission.of(Sample.class).owner(Sample::getCreatorId);
        assertThat(mapping.ownerColumnName()).isEqualTo("creator_id");
    }

    @Test
    @DisplayName("未配置的列返回 null，交由翻译层 fail-closed")
    void unconfiguredColumnsReturnNull() {
        DataPermission<Sample> mapping = DataPermission.of(Sample.class);
        assertThat(mapping.deptColumnName()).isNull();
        assertThat(mapping.ownerColumnName()).isNull();
    }
}
