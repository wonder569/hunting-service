package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Account;

/**
 * 账号新增/编辑表单 DTO。
 * accountPassword 在编辑回显时始终为 null，留空表示不修改密码。
 */
public record AccountForm(Integer id,
                          String accountNumber,
                          String accountPassword,
                          String accountUsername,
                          String accountDesc,
                          Integer chatProps,
                          Integer relateChannel,
                          Integer relateEdgeNode) {

    public static AccountForm of(Account account) {
        return new AccountForm(account.getId(), account.getAccountNumber(), null,
                account.getAccountUsername(), account.getAccountDesc(), account.getChatProps(),
                account.getRelateChannel(), account.getRelateEdgeNode());
    }
}
