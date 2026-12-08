package com.rfkj.huntingserver.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class JobMetaData {
    // 渠道地址
    private String channelUrl;
    // 登录类型
    private String loginType;
    // 权重
    private Integer weight;
    // 账号
    private String accountNumber;
    // 账号密码
    private String accountPassword;
    // 道具数量
    private Integer chatProps;
    // 任务执行节点
    private String nodeUrl;
    //  任务执行节点Token
    private String nodeToken;

    /*
        账户的profile文件路径由规则匹配，不存储在数据库
     */

}
