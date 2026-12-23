package com.nway.system.message.domain;

import com.nway.system.identity.entity.User;
import org.apache.commons.lang3.StringUtils;

import java.util.regex.Pattern;

/**
 * 接收人在各渠道的账号映射规则（发送校验与受众预览共用，保持口径一致）：
 * <ul>
 *   <li>短信：{@code sys_user.phone_number}</li>
 *   <li>邮件：{@code sys_user.email}</li>
 *   <li>企业微信：按工号映射企业微信 userid（touser）</li>
 *   <li>钉钉：按工号映射钉钉 userid（userid_list）</li>
 * </ul>
 * 映射不到或格式不合法时，发送阶段按接收人显式失败，不静默成功。
 */
public final class ChannelRecipientAccounts {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s\\r\\n]+@[^@\\s\\r\\n]+\\.[^@\\s\\r\\n]+$");

    private ChannelRecipientAccounts() {
    }

    public static String email(User user) {
        return user == null ? null : StringUtils.trimToNull(user.getEmail());
    }

    public static boolean hasValidEmail(User user) {
        return hasValidEmail(email(user));
    }

    public static boolean hasValidEmail(String email) {
        String value = StringUtils.trimToNull(email);
        return value != null && EMAIL_PATTERN.matcher(value).matches();
    }

    public static String phone(User user) {
        return user == null ? null : StringUtils.trimToNull(user.getPhoneNumber());
    }

    public static boolean hasValidPhone(User user, Pattern phonePattern) {
        return hasValidPhone(phone(user), phonePattern);
    }

    public static boolean hasValidPhone(String phone, Pattern phonePattern) {
        String value = StringUtils.trimToNull(phone);
        return value != null && phonePattern != null && phonePattern.matcher(value).matches();
    }

    public static String wxworkAccount(User user) {
        return user == null ? null : StringUtils.trimToNull(user.getEmployeeId());
    }

    public static String dingtalkAccount(User user) {
        return user == null ? null : StringUtils.trimToNull(user.getEmployeeId());
    }
}
