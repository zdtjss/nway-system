package com.nway.system.message.application.target;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.identity.entity.Role;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.entity.SysUserDept;
import com.nway.system.identity.entity.User;
import com.nway.system.identity.entity.UserRole;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.dao.MessageTargetQueryDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 受众解析：租户内解析、状态过滤、混合去重、无效目标与人数上限。
 */
class MessageTargetServiceTest {

    private MessageTargetQueryDao queryDao;
    private MessageConfigService configService;
    private MessageTargetService service;

    @BeforeEach
    void setUp() {
        queryDao = mock(MessageTargetQueryDao.class);
        configService = mock(MessageConfigService.class);
        when(configService.maxRecipients()).thenReturn(5000);
        service = new MessageTargetService(queryDao, configService);
    }

    private static User user(String employeeId, String realName, String tenantCode, String status) {
        User u = new User();
        u.setEmployeeId(employeeId);
        u.setRealName(realName);
        u.setTenantCode(tenantCode);
        u.setStatus(status);
        return u;
    }

    private static SysDept dept(String id, String name, String code, String tenantCode, String status) {
        SysDept d = new SysDept();
        d.setId(id);
        d.setDeptName(name);
        d.setDeptCode(code);
        d.setTenantCode(tenantCode);
        d.setStatus(status);
        return d;
    }

    private static SendMessageDto.MessageTargetDTO target(String type, String id) {
        return new SendMessageDto.MessageTargetDTO(type, id);
    }

    @Test
    @DisplayName("用户目标仅在本租户内且 status=using 时有效")
    void resolvesActiveUserInTenant() {
        when(queryDao.findUserByEmployeeId("EMP001")).thenReturn(user("EMP001", "张三", "t1", "using"));

        MessageTargetService.ResolvedAudience audience =
                service.resolveStrict("t1", List.of(target("USER", "EMP001")));

        assertThat(audience.recipients()).hasSize(1);
        assertThat(audience.recipients().get(0).realName()).isEqualTo("张三");
        assertThat(audience.snapshots().get(0).targetName()).isEqualTo("张三");
    }

    @Test
    @DisplayName("跨租户用户与禁用用户统一提示目标无效，不泄露存在性")
    void rejectsCrossTenantAndDisabledUser() {
        when(queryDao.findUserByEmployeeId("EMP002")).thenReturn(user("EMP002", "李四", "t2", "using"));
        when(queryDao.findUserByEmployeeId("EMP003")).thenReturn(user("EMP003", "王五", "t1", "disabled"));

        assertThatThrownBy(() -> service.resolveStrict("t1", List.of(target("USER", "EMP002"))))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("目标无效或无权限")
                .hasMessageContaining("用户 #1");
        assertThatThrownBy(() -> service.resolveStrict("t1", List.of(target("USER", "EMP003"))))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("目标无效或无权限");
    }

    @Test
    @DisplayName("部门含子部门解析并按工号去重，混合用户目标唯一")
    void resolvesDeptSubtreeAndDeduplicates() {
        when(queryDao.findDeptById("D1")).thenReturn(dept("D1", "研发部", "01", "t1", "using"));
        SysDept child = dept("D2", "后端组", "0101", "t1", "using");
        when(queryDao.queryActiveDeptSubtree("t1", "01")).thenReturn(List.of(
                dept("D1", "研发部", "01", "t1", "using"), child));
        when(queryDao.queryActiveUsersByTenantAndDeptIds("t1", java.util.Set.of("D1", "D2")))
                .thenReturn(List.of(user("EMP001", "张三", "t1", "using"), user("EMP002", "李四", "t1", "using")));
        when(queryDao.findUserByEmployeeId("EMP001")).thenReturn(user("EMP001", "张三", "t1", "using"));

        MessageTargetService.ResolvedAudience audience = service.resolveStrict("t1",
                List.of(target("DEPT", "D1"), target("USER", "EMP001")));

        assertThat(audience.recipients()).extracting(MessageTargetService.Recipient::userId)
                .containsExactly("EMP001", "EMP002");
        assertThat(audience.snapshots()).hasSize(2);
        assertThat(audience.snapshots().get(0).targetName()).isEqualTo("研发部");
    }

    @Test
    @DisplayName("部门停用或无有效成员时报错")
    void rejectsDisabledOrEmptyDept() {
        when(queryDao.findDeptById("D9")).thenReturn(dept("D9", "旧部门", "09", "t1", "disabled"));
        assertThatThrownBy(() -> service.resolveStrict("t1", List.of(target("DEPT", "D9"))))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("目标无效或无权限");

        when(queryDao.findDeptById("D3")).thenReturn(dept("D3", "空部门", "03", "t1", "using"));
        when(queryDao.queryActiveDeptSubtree("t1", "03")).thenReturn(List.of(dept("D3", "空部门", "03", "t1", "using")));
        when(queryDao.queryActiveUsersByTenantAndDeptIds("t1", java.util.Set.of("D3"))).thenReturn(List.of());
        assertThatThrownBy(() -> service.resolveStrict("t1", List.of(target("DEPT", "D3"))))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("目标无效或无权限");
    }

    @Test
    @DisplayName("部门解析包含跨部门任职（兼职）的有效用户并按工号去重")
    void resolvesDeptWithSecondaryMembership() {
        when(queryDao.findDeptById("D1")).thenReturn(dept("D1", "研发部", "01", "t1", "using"));
        when(queryDao.queryActiveDeptSubtree("t1", "01")).thenReturn(List.of(dept("D1", "研发部", "01", "t1", "using")));
        when(queryDao.queryActiveUsersByTenantAndDeptIds("t1", java.util.Set.of("D1")))
                .thenReturn(List.of(user("EMP001", "张三", "t1", "using")));
        SysUserDept relation = new SysUserDept();
        relation.setEmployeeId("EMP003");
        relation.setDeptId("D1");
        relation.setIsPrimary(false);
        relation.setTenantCode("t1");
        when(queryDao.queryUserDeptsInTenantAndDeptIds("t1", java.util.Set.of("D1")))
                .thenReturn(List.of(relation));
        when(queryDao.queryActiveUsersByEmployeeIdsInTenant("t1", java.util.Set.of("EMP003")))
                .thenReturn(List.of(user("EMP003", "王五", "t1", "using")));

        MessageTargetService.ResolvedAudience audience =
                service.resolveStrict("t1", List.of(target("DEPT", "D1")));

        assertThat(audience.recipients()).extracting(MessageTargetService.Recipient::userId)
                .containsExactly("EMP001", "EMP003");
    }

    @Test
    @DisplayName("public 共享角色可在租户内解析为绑定用户")
    void resolvesPublicRoleWithinTenant() {
        Role role = new Role();
        role.setId("R_PUBLIC");
        role.setRoleName("公共审批人");
        role.setTenantCode("public");
        when(queryDao.findRoleById("R_PUBLIC")).thenReturn(role);
        UserRole binding = new UserRole();
        binding.setRoleId("R_PUBLIC");
        binding.setEmployeeId("EMP001");
        binding.setTenantCode("t1");
        when(queryDao.queryRoleBindingsInTenant("R_PUBLIC", "t1")).thenReturn(List.of(binding));
        when(queryDao.queryActiveUsersByEmployeeIdsInTenant("t1", java.util.Set.of("EMP001")))
                .thenReturn(List.of(user("EMP001", "张三", "t1", "using")));

        MessageTargetService.ResolvedAudience audience =
                service.resolveStrict("t1", List.of(target("ROLE", "R_PUBLIC")));

        assertThat(audience.recipients()).hasSize(1);
        assertThat(audience.snapshots().get(0).targetName()).isEqualTo("公共审批人");
    }

    @Test
    @DisplayName("受众预览按所选渠道统计可送达人数与缺失项")
    void previewReportsChannelDeliverability() {
        User withContact = user("EMP001", "张三", "t1", "using");
        withContact.setPhoneNumber("13800138000");
        withContact.setEmail("zhangsan@example.com");
        User withoutContact = user("EMP002", "李四", "t1", "using");
        when(queryDao.findUserByEmployeeId("EMP001")).thenReturn(withContact);
        when(queryDao.findUserByEmployeeId("EMP002")).thenReturn(withoutContact);
        when(configService.smsPhonePattern()).thenReturn(
                java.util.regex.Pattern.compile("^(?:1[3-9]\\d{9}|\\+?[1-9]\\d{6,14})$"));
        when(configService.isChannelEnabled(org.mockito.ArgumentMatchers.any())).thenReturn(true);

        var preview = service.preview("t1",
                List.of(target("USER", "EMP001"), target("USER", "EMP002")),
                List.of("sms", "email", "wxwork", "dingtalk"));

        assertThat(preview.getRecipientCount()).isEqualTo(2);
        assertThat(preview.getChannelPreviews()).hasSize(4);
        assertThat(channelPreview(preview, "sms").getDeliverableCount()).isEqualTo(1);
        assertThat(channelPreview(preview, "sms").getUndeliverableCount()).isEqualTo(1);
        assertThat(channelPreview(preview, "email").getDeliverableCount()).isEqualTo(1);
        assertThat(channelPreview(preview, "email").getMessage()).contains("1 人未配置有效邮箱");
        assertThat(channelPreview(preview, "wxwork").getDeliverableCount()).isEqualTo(2);
        assertThat(channelPreview(preview, "dingtalk").getDeliverableCount()).isEqualTo(2);
    }

    private static com.nway.system.message.web.model.TargetPreviewVO.ChannelPreview channelPreview(
            com.nway.system.message.web.model.TargetPreviewVO preview, String channel) {
        return preview.getChannelPreviews().stream()
                .filter(item -> channel.equals(item.getChannel()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    @DisplayName("角色必须属于发送租户，成员取租户内有效用户")
    void resolvesRoleWithinTenant() {
        Role role = new Role();
        role.setId("R1");
        role.setRoleName("审批人");
        role.setTenantCode("t1");
        when(queryDao.findRoleById("R1")).thenReturn(role);
        UserRole binding = new UserRole();
        binding.setRoleId("R1");
        binding.setEmployeeId("EMP001");
        binding.setTenantCode("t1");
        when(queryDao.queryRoleBindingsInTenant("R1", "t1")).thenReturn(List.of(binding));
        when(queryDao.queryActiveUsersByEmployeeIdsInTenant("t1", java.util.Set.of("EMP001")))
                .thenReturn(List.of(user("EMP001", "张三", "t1", "using")));

        MessageTargetService.ResolvedAudience audience =
                service.resolveStrict("t1", List.of(target("ROLE", "R1")));

        assertThat(audience.recipients()).hasSize(1);
        assertThat(audience.snapshots().get(0).targetName()).isEqualTo("审批人");
    }

    @Test
    @DisplayName("接收人数上限校验")
    void rejectsOverLimit() {
        when(configService.maxRecipients()).thenReturn(1);
        when(queryDao.findUserByEmployeeId("EMP001")).thenReturn(user("EMP001", "张三", "t1", "using"));
        when(queryDao.findUserByEmployeeId("EMP002")).thenReturn(user("EMP002", "李四", "t1", "using"));

        assertThatThrownBy(() -> service.resolveStrict("t1",
                List.of(target("USER", "EMP001"), target("USER", "EMP002"))))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("单次接收人数超过上限 1");
    }

    @Test
    @DisplayName("预览不抛错，返回无效目标提示与有效人数样例")
    void previewReportsInvalidAndValidTargets() {
        when(queryDao.findUserByEmployeeId("EMP001")).thenReturn(user("EMP001", "张三", "t1", "using"));
        when(queryDao.findUserByEmployeeId("EMP404")).thenReturn(null);

        var preview = service.preview("t1", List.of(target("USER", "EMP001"), target("USER", "EMP404")));

        assertThat(preview.getRecipientCount()).isEqualTo(1);
        assertThat(preview.getTargets()).hasSize(2);
        assertThat(preview.getTargets().get(0).isValid()).isTrue();
        assertThat(preview.getTargets().get(1).isValid()).isFalse();
        assertThat(preview.getSample()).hasSize(1);
        assertThat(preview.getSample().get(0).getUserId()).isEqualTo("EMP001");
    }

    @Test
    @DisplayName("空目标与不支持的旧目标类型报错")
    void rejectsEmptyAndUnknownTargetType() {
        assertThatThrownBy(() -> service.resolveStrict("t1", List.of()))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("消息目标不能为空");
        SendMessageDto.MessageTargetDTO dto = new SendMessageDto.MessageTargetDTO();
        dto.setTargetType(9);
        dto.setTargetId("X");
        assertThatThrownBy(() -> service.resolveStrict("t1", List.of(dto)))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("目标类型不支持");
    }
}
