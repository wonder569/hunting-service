package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Account;

/**
 * 账号列表 DTO：不含 accountPassword；渠道/节点只给 ID 与名称，避免前端再查一次。
 */
public record AccountDto(Integer id,
                         String accountNumber,
                         String accountUsername,
                         String accountDesc,
                         Integer chatProps,
                         Integer relateChannel,
                         String relateChannelName,
                         Integer relateEdgeNode,
                         String relateEdgeNodeName) {

    public static AccountDto of(Account account, String channelName, String nodeName) {
        return new AccountDto(
                account.getId(),
                account.getAccountNumber(),
                account.getAccountUsername(),
                account.getAccountDesc(),
                account.getChatProps(),
                account.getRelateChannel(),
                channelName,
                account.getRelateEdgeNode(),
                nodeName
        );
    }
}
