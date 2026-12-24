package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 账号聊天道具（chatProps）配额管理。
 *
 * <p>扣减用带条件的原子 UPDATE 完成，只有余量足够时才生效，避免并发调度把道具扣成负数；
 * {@code chatProps} 为 null 视为没有道具。执行失败时由调用方 {@link #restore} 回补。</p>
 */
@Service
public class AccountQuotaService {

    private final AccountRepo accounts;

    public AccountQuotaService(AccountRepo accounts) {
        this.accounts = accounts;
    }

    /** 所有还有道具的账号，按 id 稳定排序。 */
    @Transactional(readOnly = true)
    public List<Account> findUsable() {
        return accounts.findByChatPropsGreaterThanOrderByIdAsc(0);
    }

    /** 指定渠道下还有道具的账号。 */
    @Transactional(readOnly = true)
    public List<Account> findUsable(Integer channelId) {
        List<Account> usable = findUsable();
        if (channelId == null) {
            return usable;
        }
        List<Account> result = new ArrayList<>();
        for (Account account : usable) {
            if (channelId.equals(account.getRelateChannel())) {
                result.add(account);
            }
        }
        return result;
    }

    /**
     * 消费道具：余量不足时抛 409，不做部分扣减。
     *
     * @return 扣减后的账号记录
     */
    @Transactional
    public Account consume(Integer accountId, Integer chatPropsNum) {
        int num = requirePositive(accountId, chatPropsNum);
        int updated = accounts.consumeChatProps(accountId, num);
        if (updated == 0) {
            Account account = accounts.findById(accountId)
                    .orElseThrow(() -> ApiException.notFound("账号不存在：" + accountId));
            throw ApiException.conflict("账号聊天道具不足：当前 "
                    + (account.getChatProps() == null ? 0 : account.getChatProps()) + "，需要 " + num);
        }
        return requireAccount(accountId);
    }

    /**
     * 回补道具（执行失败退还）。
     *
     * @return 回补后的账号记录
     */
    @Transactional
    public Account restore(Integer accountId, Integer chatPropsNum) {
        int num = requirePositive(accountId, chatPropsNum);
        int updated = accounts.restoreChatProps(accountId, num);
        if (updated == 0) {
            throw ApiException.notFound("账号不存在：" + accountId);
        }
        return requireAccount(accountId);
    }

    private Account requireAccount(Integer accountId) {
        return accounts.findById(accountId)
                .orElseThrow(() -> ApiException.notFound("账号不存在：" + accountId));
    }

    private static int requirePositive(Integer accountId, Integer chatPropsNum) {
        if (accountId == null) {
            throw ApiException.badRequest("accountId 不能为空");
        }
        if (chatPropsNum == null || chatPropsNum <= 0) {
            throw ApiException.badRequest("道具数量必须为正整数");
        }
        return chatPropsNum;
    }
}