package com.nway.system.ai.service;

import com.nway.system.ai.dao.AiInterfaceDao;
import com.nway.system.ai.dao.AiInterfaceGroupDao;
import com.nway.system.ai.domain.AiFieldDef;
import com.nway.system.ai.domain.AiGroupStep;
import com.nway.system.ai.domain.AiInterfaceConfig;
import com.nway.system.ai.domain.AiInterfaceGroupConfig;
import com.nway.system.ai.entity.AiInterface;
import com.nway.system.authorization.service.grant.AuthorizationGuard;
import com.nway.system.configcenter.NwayConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("AiInterfaceGroupService：接口组结构与写接口约束校验")
class AiInterfaceGroupServiceTest {

    private AiInterfaceDao interfaceDao;
    private AiInterfaceService interfaceService;
    private AiInterfaceGroupService groupService;

    @BeforeEach
    void setUp() {
        interfaceDao = mock(AiInterfaceDao.class);
        interfaceService = mock(AiInterfaceService.class);
        NwayConfigService configService = mock(NwayConfigService.class);
        when(configService.getInt(anyString(), anyInt())).thenReturn(10);
        AiInterface read = entity("query_employee", "查询员工", "READ");
        AiInterface balance = entity("query_leave_balance", "查询假期余额", "READ");
        AiInterface submit = entity("leave_submit", "提交请假申请", "WRITE");
        AiInterface notify = entity("leave_notify", "通知审批人", "WRITE");
        when(interfaceDao.queryByCode(anyString())).thenAnswer(invocation -> {
            String code = invocation.getArgument(0);
            return switch (code) {
                case "query_employee" -> read;
                case "query_leave_balance" -> balance;
                case "leave_submit" -> submit;
                case "leave_notify" -> notify;
                default -> null;
            };
        });
        when(interfaceService.toConfig(any(AiInterface.class))).thenAnswer(invocation -> {
            AiInterface entity = invocation.getArgument(0);
            AiInterfaceConfig config = new AiInterfaceConfig();
            config.setInterfaceCode(entity.getInterfaceCode());
            config.setName(entity.getName());
            config.setRiskLevel(entity.getRiskLevel());
            config.setStatus(entity.getStatus());
            config.setTenantCode(entity.getTenantCode());
            config.setInputSchema(new ArrayList<>());
            return config;
        });
        groupService = new AiInterfaceGroupService(
                mock(AiInterfaceGroupDao.class),
                interfaceDao,
                interfaceService,
                mock(AiPermissionService.class),
                configService,
                mock(AuthorizationGuard.class),
                mock(com.nway.system.authorization.dao.GrantDao.class),
                mock(com.nway.system.identity.dao.RoleDao.class));
    }

    @Test
    @DisplayName("合法组：1 个只读主目标 + 2 个只读支撑步骤")
    void acceptsReadOnlyGroup() {
        AiInterfaceGroupConfig config = group("query_employee",
                step(1, "employee", "query_employee", "TARGET"),
                step(2, "balance", "query_leave_balance", "SUPPORT"));
        assertThat(groupService.structureErrors(config, "default")).isEmpty();
    }

    @Test
    @DisplayName("主目标不唯一时拒绝保存")
    void rejectsMultipleTargets() {
        AiInterfaceGroupConfig config = group("query_employee",
                step(1, "employee", "query_employee", "TARGET"),
                step(2, "balance", "query_leave_balance", "TARGET"));
        assertThat(groupService.structureErrors(config, "default"))
                .anyMatch(error -> error.contains("TARGET"));
    }

    @Test
    @DisplayName("targetInterfaceCode 必须与 TARGET 步骤一致")
    void rejectsTargetMismatch() {
        AiInterfaceGroupConfig config = group("leave_submit",
                step(1, "employee", "query_employee", "TARGET"));
        assertThat(groupService.structureErrors(config, "default"))
                .anyMatch(error -> error.contains("targetInterfaceCode"));
    }

    @Test
    @DisplayName("写接口不能配置为支撑步骤")
    void rejectsWriteSupportStep() {
        AiInterfaceGroupConfig config = group("leave_submit",
                step(1, "employee", "query_employee", "SUPPORT"),
                step(2, "submit", "leave_submit", "TARGET"),
                step(3, "notify", "leave_notify", "SUPPORT"));
        assertThat(groupService.structureErrors(config, "default"))
                .anyMatch(error -> error.contains("GROUP_WRITE_STEP_NOT_TARGET"))
                .anyMatch(error -> error.contains("GROUP_MULTIPLE_WRITES_NOT_SUPPORTED"));
    }

    @Test
    @DisplayName("stepNo 必须从 1 连续、stepKey 唯一")
    void rejectsInvalidStepSequence() {
        AiInterfaceGroupConfig config = group("query_employee",
                step(2, "employee", "query_employee", "TARGET"),
                step(3, "balance", "query_leave_balance", "SUPPORT"));
        assertThat(groupService.structureErrors(config, "default"))
                .anyMatch(error -> error.contains("stepNo"));
    }

    @Test
    @DisplayName("用户填写字段数只统计模型可见的必填叶子字段")
    void countsRequiredModelFields() {
        AiInterfaceConfig config = new AiInterfaceConfig();
        List<AiFieldDef> fields = new ArrayList<>();
        fields.add(field("leaveType", true, null));
        fields.add(field("startDate", true, null));
        fields.add(field("reason", false, null));
        AiFieldDef injected = field("employeeId", true, null);
        injected.setValueSource("USER_CONTEXT");
        fields.add(injected);
        AiFieldDef nested = field("detail", true, List.of(field("days", true, null)));
        fields.add(nested);
        config.setInputSchema(fields);
        // leaveType + startDate + detail.days，employeeId 由后端注入不计数
        assertThat(groupService.userFilledFieldCount(config)).isEqualTo(3);
    }

    private AiInterfaceGroupConfig group(String targetCode, AiGroupStep... steps) {
        AiInterfaceGroupConfig config = new AiInterfaceGroupConfig();
        config.setGroupCode("leave_apply");
        config.setName("员工请假申请");
        config.setDescription("查询员工与假期余额后提交请假申请");
        config.setAppCode("bpm");
        config.setTargetInterfaceCode(targetCode);
        config.setSteps(new ArrayList<>(List.of(steps)));
        return config;
    }

    private AiGroupStep step(int stepNo, String stepKey, String interfaceCode, String role) {
        AiGroupStep step = new AiGroupStep();
        step.setStepNo(stepNo);
        step.setStepKey(stepKey);
        step.setInterfaceCode(interfaceCode);
        step.setRole(role);
        return step;
    }

    private AiFieldDef field(String key, boolean required, List<AiFieldDef> properties) {
        AiFieldDef field = new AiFieldDef();
        field.setKey(key);
        field.setLabel(key);
        field.setType(properties == null ? "STRING" : "OBJECT");
        field.setRequired(required);
        field.setProperties(properties);
        return field;
    }

    private AiInterface entity(String code, String name, String risk) {
        AiInterface entity = new AiInterface();
        entity.setInterfaceCode(code);
        entity.setName(name);
        entity.setRiskLevel(risk);
        entity.setStatus("PUBLISHED");
        entity.setTenantCode("default");
        return entity;
    }
}
