package com.nway.system.message.application.target;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.entity.Role;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.entity.SysUserDept;
import com.nway.system.identity.entity.User;
import com.nway.system.identity.entity.UserRole;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.dao.MessageTargetQueryDao;
import com.nway.system.message.domain.ChannelRecipientAccounts;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import com.nway.system.message.domain.MessageTargetType;
import com.nway.system.message.entity.MessageTarget;
import com.nway.system.message.web.model.TargetDeptVO;
import com.nway.system.message.web.model.TargetPreviewVO;
import com.nway.system.message.web.model.TargetRoleVO;
import com.nway.system.message.web.model.TargetUserVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 统一受众解析服务：
 * <ul>
 *   <li>只在有效发送租户内解析：用户按工号且 status=using；部门按 dept_code 前缀取子树（含主部门与跨部门任职）；</li>
 *   <li>角色支持本租户角色与 public 共享角色，成员仅取该租户内绑定且有效的用户；</li>
 *   <li>多目标按工号去重；无效目标统一模糊提示，不泄露跨租户存在性；</li>
 *   <li>解析结果为空或超限显式报错；预览无副作用并给出无效/空目标、按渠道可送达人数提示。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class MessageTargetService {

    private static final int MAX_TARGET_ITEMS = 1000;
    private static final int MAX_PICKER_OPTIONS = 50;

    private final MessageTargetQueryDao queryDao;
    private final MessageConfigService configService;

    public record Recipient(String userId, String realName, String phoneNumber, String email) {
    }

    public record TargetSnapshot(MessageTargetType type, String targetId, String targetName) {
    }

    public record ResolvedAudience(List<Recipient> recipients, List<TargetSnapshot> snapshots) {
    }

    private record SingleResult(boolean valid, String targetName, String message, List<Recipient> recipients) {
        static SingleResult invalid(String message) {
            return new SingleResult(false, null, message, List.of());
        }
    }

    /**
     * 严格解析受众（发送前强制校验）。
     */
    public ResolvedAudience resolveStrict(String tenantCode, List<SendMessageDto.MessageTargetDTO> rawTargets) {
        if (rawTargets == null || rawTargets.isEmpty()) {
            throw new NwaySystemException(MessageErrorCodes.TARGET_EMPTY);
        }
        if (rawTargets.size() > MAX_TARGET_ITEMS) {
            throw new NwaySystemException("目标数量超过上限 " + MAX_TARGET_ITEMS);
        }
        Map<String, Recipient> recipientMap = new LinkedHashMap<>();
        List<TargetSnapshot> snapshots = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (int i = 0; i < rawTargets.size(); i++) {
            SendMessageDto.MessageTargetDTO raw = rawTargets.get(i);
            int index = i + 1;
            if (raw == null) {
                errors.add("目标 #" + index + " 不能为空");
                continue;
            }
            MessageTargetType type = MessageTargetType.parse(raw.getTargetType(), raw.resolveTypeName());
            String targetId = raw.resolveId();
            if (StringUtils.isBlank(targetId)) {
                errors.add("目标 #" + index + " 缺少标识");
                continue;
            }
            SingleResult result = resolveSingle(tenantCode, type, targetId);
            if (!result.valid()) {
                errors.add(MessageErrorCodes.TARGET_INVALID + "：" + type.getDesc() + " #" + index);
                continue;
            }
            snapshots.add(new TargetSnapshot(type, targetId, result.targetName()));
            for (Recipient recipient : result.recipients()) {
                recipientMap.putIfAbsent(recipient.userId(), recipient);
            }
        }
        if (!errors.isEmpty()) {
            throw new NwaySystemException(String.join("；", errors));
        }
        if (recipientMap.isEmpty()) {
            throw new NwaySystemException(MessageErrorCodes.TARGET_INVALID);
        }
        int maxRecipients = configService.maxRecipients();
        if (recipientMap.size() > maxRecipients) {
            throw new NwaySystemException(String.format(MessageErrorCodes.RECIPIENT_LIMIT, maxRecipients));
        }
        return new ResolvedAudience(new ArrayList<>(recipientMap.values()), snapshots);
    }

    /**
     * 预览受众：不抛目标无效异常，返回每个目标的解析结果与样例。
     */
    public TargetPreviewVO preview(String tenantCode, List<SendMessageDto.MessageTargetDTO> rawTargets) {
        return preview(tenantCode, rawTargets, null);
    }

    /**
     * 预览受众（含渠道维度统计）：按所选渠道统计可送达人数与缺失项。
     */
    public TargetPreviewVO preview(String tenantCode, List<SendMessageDto.MessageTargetDTO> rawTargets,
                                   List<String> channels) {
        TargetPreviewVO vo = new TargetPreviewVO();
        List<TargetPreviewVO.TargetItem> items = new ArrayList<>();
        Map<String, Recipient> recipientMap = new LinkedHashMap<>();
        if (rawTargets != null) {
            for (int i = 0; i < rawTargets.size(); i++) {
                SendMessageDto.MessageTargetDTO raw = rawTargets.get(i);
                TargetPreviewVO.TargetItem item = new TargetPreviewVO.TargetItem();
                if (raw == null) {
                    item.setValid(false);
                    item.setMessage("目标不能为空");
                    items.add(item);
                    continue;
                }
                String typeName = StringUtils.defaultIfBlank(raw.resolveTypeName(), String.valueOf(raw.getTargetType()));
                item.setType(typeName);
                item.setTargetId(raw.resolveId());
                if (StringUtils.isBlank(raw.resolveId())) {
                    item.setValid(false);
                    item.setMessage("目标标识不能为空");
                    items.add(item);
                    continue;
                }
                MessageTargetType type;
                try {
                    type = MessageTargetType.parse(raw.getTargetType(), raw.resolveTypeName());
                } catch (NwaySystemException e) {
                    item.setValid(false);
                    item.setMessage(e.getMessage());
                    items.add(item);
                    continue;
                }
                SingleResult result = resolveSingle(tenantCode, type, raw.resolveId());
                item.setValid(result.valid());
                item.setTargetName(result.targetName());
                item.setResolvedCount(result.recipients().size());
                item.setMessage(result.valid() ? null : result.message());
                if (result.valid()) {
                    for (Recipient recipient : result.recipients()) {
                        recipientMap.putIfAbsent(recipient.userId(), recipient);
                    }
                }
                items.add(item);
            }
        }
        vo.setTargets(items);
        vo.setRecipientCount(recipientMap.size());
        List<TargetPreviewVO.RecipientSample> samples = new ArrayList<>();
        for (Recipient recipient : recipientMap.values()) {
            if (samples.size() >= 20) {
                break;
            }
            TargetPreviewVO.RecipientSample sample = new TargetPreviewVO.RecipientSample();
            sample.setUserId(recipient.userId());
            sample.setRealName(recipient.realName());
            samples.add(sample);
        }
        vo.setSample(samples);
        vo.setChannelPreviews(buildChannelPreviews(channels, recipientMap.values()));
        return vo;
    }

    /**
     * 草稿保存：宽松解析目标名称快照（不因不存在/跨租户目标阻断草稿），仅校验目标类型与标识结构。
     */
    public List<MessageTarget> buildDraftTargets(String messageId, String tenantCode,
                                                 List<SendMessageDto.MessageTargetDTO> rawTargets) {
        if (rawTargets == null || rawTargets.isEmpty()) {
            throw new NwaySystemException(MessageErrorCodes.TARGET_EMPTY);
        }
        if (rawTargets.size() > MAX_TARGET_ITEMS) {
            throw new NwaySystemException("目标数量超过上限 " + MAX_TARGET_ITEMS);
        }
        List<MessageTarget> result = new ArrayList<>();
        for (int i = 0; i < rawTargets.size(); i++) {
            SendMessageDto.MessageTargetDTO raw = rawTargets.get(i);
            if (raw == null) {
                throw new NwaySystemException("目标 #" + (i + 1) + " 不能为空");
            }
            MessageTargetType type = MessageTargetType.parse(raw.getTargetType(), raw.resolveTypeName());
            String targetId = raw.resolveId();
            if (StringUtils.isBlank(targetId)) {
                throw new NwaySystemException("目标 #" + (i + 1) + " 缺少标识");
            }
            SingleResult resolved = resolveSingle(tenantCode, type, targetId);
            MessageTarget target = new MessageTarget();
            target.setMessageId(messageId);
            target.setTargetType(type.getCode());
            target.setTargetId(targetId);
            target.setTargetName(resolved.valid() ? StringUtils.defaultString(resolved.targetName()) : "");
            result.add(target);
        }
        return result;
    }

    /**
     * 将存储的目标行转换为解析入参（草稿提交发送）。
     */
    public List<SendMessageDto.MessageTargetDTO> fromTargetEntities(List<MessageTarget> targets) {
        List<SendMessageDto.MessageTargetDTO> result = new ArrayList<>();
        if (targets == null) {
            return result;
        }
        for (MessageTarget target : targets) {
            SendMessageDto.MessageTargetDTO dto = new SendMessageDto.MessageTargetDTO();
            dto.setTargetType(target.getTargetType());
            dto.setTargetId(target.getTargetId());
            result.add(dto);
        }
        return result;
    }

    public List<MessageTarget> toTargetEntities(String messageId, List<TargetSnapshot> snapshots) {
        List<MessageTarget> result = new ArrayList<>();
        for (TargetSnapshot snapshot : snapshots) {
            MessageTarget target = new MessageTarget();
            target.setMessageId(messageId);
            target.setTargetType(snapshot.type().getCode());
            target.setTargetId(snapshot.targetId());
            target.setTargetName(StringUtils.defaultString(snapshot.targetName()));
            result.add(target);
        }
        return result;
    }

    // ==================== 目标选择器 ====================

    /**
     * 部门树：仅返回有效发送租户下的在用部门。
     */
    public List<TargetDeptVO> listDeptTree(String tenantCode) {
        List<SysDept> depts = TenantUtil.callAsSystem(() -> queryDao.queryActiveDepts(tenantCode));
        if (depts == null || depts.isEmpty()) {
            return List.of();
        }
        Map<String, TargetDeptVO> nodes = new LinkedHashMap<>();
        for (SysDept dept : depts) {
            TargetDeptVO node = new TargetDeptVO();
            node.setId(dept.getId());
            node.setDeptCode(dept.getDeptCode());
            node.setDeptName(dept.getDeptName());
            node.setParentId(dept.getParentId());
            node.setChildren(new ArrayList<>());
            nodes.put(dept.getId(), node);
        }
        List<TargetDeptVO> roots = new ArrayList<>();
        for (SysDept dept : depts) {
            TargetDeptVO node = nodes.get(dept.getId());
            TargetDeptVO parent = StringUtils.isBlank(dept.getParentId()) ? null : nodes.get(dept.getParentId());
            if (parent == null || parent == node) {
                roots.add(node);
            } else {
                parent.getChildren().add(node);
            }
        }
        return roots;
    }

    /**
     * 用户搜索：按姓名/工号模糊搜索有效用户，可按部门（含子部门、含跨部门任职）过滤。
     */
    public List<TargetUserVO> searchUsers(String tenantCode, String keyword, String deptId) {
        Collection<String> deptIds = null;
        if (StringUtils.isNotBlank(deptId)) {
            SysDept dept = TenantUtil.callAsSystem(() -> queryDao.findDeptById(deptId));
            if (dept == null || !tenantCode.equals(dept.getTenantCode())
                    || !"using".equals(dept.getStatus()) || StringUtils.isBlank(dept.getDeptCode())) {
                return List.of();
            }
            Set<String> ids = new LinkedHashSet<>();
            ids.add(dept.getId());
            List<SysDept> subtree = TenantUtil.callAsSystem(
                    () -> queryDao.queryActiveDeptSubtree(tenantCode, dept.getDeptCode()));
            if (subtree != null) {
                for (SysDept item : subtree) {
                    ids.add(item.getId());
                }
            }
            deptIds = ids;
        }
        Collection<String> filterDeptIds = deptIds;
        List<User> users = TenantUtil.callAsSystem(() -> queryDao.searchActiveUsers(
                tenantCode, StringUtils.trimToNull(keyword), filterDeptIds, MAX_PICKER_OPTIONS));
        if (users == null || users.isEmpty()) {
            return List.of();
        }
        Set<String> resultDeptIds = users.stream().map(User::getDeptId)
                .filter(StringUtils::isNotBlank).collect(Collectors.toSet());
        Map<String, String> deptNameMap = new HashMap<>();
        if (!resultDeptIds.isEmpty()) {
            List<SysDept> depts = TenantUtil.callAsSystem(() -> queryDao.queryDeptsByIds(resultDeptIds));
            if (depts != null) {
                for (SysDept dept : depts) {
                    deptNameMap.put(dept.getId(), dept.getDeptName());
                }
            }
        }
        List<TargetUserVO> result = new ArrayList<>();
        for (User user : users) {
            TargetUserVO vo = new TargetUserVO();
            vo.setEmployeeId(user.getEmployeeId());
            vo.setRealName(user.getRealName());
            vo.setDeptId(user.getDeptId());
            vo.setDeptName(deptNameMap.get(user.getDeptId()));
            result.add(vo);
        }
        return result;
    }

    /**
     * 角色搜索：本租户角色 + public 共享角色。
     */
    public List<TargetRoleVO> searchRoles(String tenantCode, String keyword) {
        List<Role> roles = TenantUtil.callAsSystem(() -> queryDao.searchActiveRoles(
                tenantCode, StringUtils.trimToNull(keyword), MAX_PICKER_OPTIONS));
        if (roles == null || roles.isEmpty()) {
            return List.of();
        }
        List<TargetRoleVO> result = new ArrayList<>();
        for (Role role : roles) {
            TargetRoleVO vo = new TargetRoleVO();
            vo.setId(role.getId());
            vo.setRoleCode(role.getRoleCode());
            vo.setRoleName(role.getRoleName());
            vo.setTenantCode(role.getTenantCode());
            result.add(vo);
        }
        return result;
    }

    // ==================== 单目标解析 ====================

    private SingleResult resolveSingle(String tenantCode, MessageTargetType type, String targetId) {
        return TenantUtil.callAsSystem(() -> switch (type) {
            case USER -> resolveUser(tenantCode, targetId);
            case DEPT -> resolveDept(tenantCode, targetId);
            case ROLE -> resolveRole(tenantCode, targetId);
        });
    }

    private SingleResult resolveUser(String tenantCode, String employeeId) {
        User user = queryDao.findUserByEmployeeId(employeeId);
        if (user == null || !tenantCode.equals(user.getTenantCode()) || !"using".equals(user.getStatus())) {
            return SingleResult.invalid(MessageErrorCodes.TARGET_INVALID);
        }
        return new SingleResult(true, StringUtils.defaultString(user.getRealName()), null,
                List.of(toRecipient(user)));
    }

    private SingleResult resolveDept(String tenantCode, String deptId) {
        SysDept dept = queryDao.findDeptById(deptId);
        if (dept == null || !tenantCode.equals(dept.getTenantCode())
                || !"using".equals(dept.getStatus()) || StringUtils.isBlank(dept.getDeptCode())) {
            return SingleResult.invalid(MessageErrorCodes.TARGET_INVALID);
        }
        List<SysDept> subtree = queryDao.queryActiveDeptSubtree(tenantCode, dept.getDeptCode());
        Set<String> deptIds = new LinkedHashSet<>();
        deptIds.add(dept.getId());
        if (subtree != null) {
            for (SysDept item : subtree) {
                deptIds.add(item.getId());
            }
        }
        List<User> users = new ArrayList<>();
        List<User> primaryUsers = queryDao.queryActiveUsersByTenantAndDeptIds(tenantCode, deptIds);
        if (primaryUsers != null) {
            users.addAll(primaryUsers);
        }
        // 跨部门任职（兼职）：sys_user_dept 中挂在该部门子树下的有效用户同样纳入
        List<SysUserDept> userDepts = queryDao.queryUserDeptsInTenantAndDeptIds(tenantCode, deptIds);
        if (userDepts != null && !userDepts.isEmpty()) {
            Set<String> extraEmployeeIds = new LinkedHashSet<>();
            for (SysUserDept relation : userDepts) {
                if (StringUtils.isNotBlank(relation.getEmployeeId())) {
                    extraEmployeeIds.add(relation.getEmployeeId());
                }
            }
            if (!extraEmployeeIds.isEmpty()) {
                List<User> extraUsers = queryDao.queryActiveUsersByEmployeeIdsInTenant(tenantCode, extraEmployeeIds);
                if (extraUsers != null) {
                    users.addAll(extraUsers);
                }
            }
        }
        if (users.isEmpty()) {
            return new SingleResult(false, StringUtils.defaultString(dept.getDeptName()), "未找到有效接收人", List.of());
        }
        Map<String, Recipient> recipients = new LinkedHashMap<>();
        for (User user : users) {
            recipients.putIfAbsent(user.getEmployeeId(), toRecipient(user));
        }
        return new SingleResult(true, StringUtils.defaultString(dept.getDeptName()), null,
                new ArrayList<>(recipients.values()));
    }

    private SingleResult resolveRole(String tenantCode, String roleId) {
        Role role = queryDao.findRoleById(roleId);
        // 角色可以属于本租户，也可以为 public 共享角色（绑定关系归属用户租户）
        if (role == null || !(tenantCode.equals(role.getTenantCode())
                || TenantUtil.PUBLIC_TENANT_CODE.equals(role.getTenantCode()))) {
            return SingleResult.invalid(MessageErrorCodes.TARGET_INVALID);
        }
        List<UserRole> bindings = queryDao.queryRoleBindingsInTenant(roleId, tenantCode);
        Set<String> employeeIds = new LinkedHashSet<>();
        if (bindings != null) {
            for (UserRole binding : bindings) {
                if (StringUtils.isNotBlank(binding.getEmployeeId())) {
                    employeeIds.add(binding.getEmployeeId());
                }
            }
        }
        List<User> users = queryDao.queryActiveUsersByEmployeeIdsInTenant(tenantCode, employeeIds);
        if (users == null || users.isEmpty()) {
            return new SingleResult(false, StringUtils.defaultString(role.getRoleName()), "未找到有效接收人", List.of());
        }
        Map<String, Recipient> recipients = new LinkedHashMap<>();
        for (User user : users) {
            recipients.putIfAbsent(user.getEmployeeId(), toRecipient(user));
        }
        return new SingleResult(true, StringUtils.defaultString(role.getRoleName()), null,
                new ArrayList<>(recipients.values()));
    }

    private static Recipient toRecipient(User user) {
        return new Recipient(user.getEmployeeId(), StringUtils.defaultString(user.getRealName()),
                ChannelRecipientAccounts.phone(user), ChannelRecipientAccounts.email(user));
    }

    // ==================== 渠道可送达预览 ====================

    private List<TargetPreviewVO.ChannelPreview> buildChannelPreviews(List<String> channelCodes,
                                                                     Collection<Recipient> recipients) {
        List<TargetPreviewVO.ChannelPreview> result = new ArrayList<>();
        if (channelCodes == null || channelCodes.isEmpty()) {
            return result;
        }
        Set<MessageChannel> channels = new LinkedHashSet<>();
        for (String raw : channelCodes) {
            MessageChannel channel = resolveChannel(raw);
            if (channel != null) {
                channels.add(channel);
            }
        }
        Pattern phonePattern = channels.contains(MessageChannel.SMS) ? configService.smsPhonePattern() : null;
        for (MessageChannel channel : channels) {
            TargetPreviewVO.ChannelPreview preview = new TargetPreviewVO.ChannelPreview();
            preview.setChannel(channel.getCode());
            preview.setName(channel.getDesc());
            preview.setEnabled(configService.isChannelEnabled(channel));
            preview.setDisabledReason(configService.disabledReason(channel));
            int deliverable = 0;
            for (Recipient recipient : recipients) {
                if (isDeliverable(channel, recipient, phonePattern)) {
                    deliverable++;
                }
            }
            int undeliverable = recipients.size() - deliverable;
            preview.setDeliverableCount(deliverable);
            preview.setUndeliverableCount(undeliverable);
            if (undeliverable > 0) {
                String missing = missingAccountText(channel);
                if (missing != null) {
                    preview.setMessage(undeliverable + " 人" + missing);
                }
            }
            result.add(preview);
        }
        return result;
    }

    private static boolean isDeliverable(MessageChannel channel, Recipient recipient, Pattern phonePattern) {
        return switch (channel) {
            case INBOX -> true;
            case SMS -> ChannelRecipientAccounts.hasValidPhone(recipient.phoneNumber(), phonePattern);
            case EMAIL -> ChannelRecipientAccounts.hasValidEmail(recipient.email());
            case WXWORK, DINGTALK -> StringUtils.isNotBlank(recipient.userId());
        };
    }

    private static String missingAccountText(MessageChannel channel) {
        return switch (channel) {
            case SMS -> "未配置有效手机号";
            case EMAIL -> "未配置有效邮箱";
            case WXWORK -> "缺少有效工号，无法映射企业微信账号";
            case DINGTALK -> "缺少有效工号，无法映射钉钉账号";
            default -> null;
        };
    }

    private static MessageChannel resolveChannel(String raw) {
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        String token = raw.trim().toLowerCase(Locale.ROOT);
        if ("inner".equals(token) || "inner_pop".equals(token)) {
            return MessageChannel.INBOX;
        }
        if ("dingding".equals(token)) {
            return MessageChannel.DINGTALK;
        }
        return MessageChannel.ofNullable(token);
    }
}
