package com.nway.system.message.web.model;

import com.nway.system.common.web.PageParam;
import lombok.Data;

@Data
public class MessageTemplateQuery extends PageParam {
    private String code;
    private String name;
    private String channel;
    private String status;
}
