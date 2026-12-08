package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService extends AbstractCrudService<Account> {
    private final AccountRepo accountRepo;
    private final ChannelRepo channelRepo;
    private final EdgeNodeRepo edgeNodeRepo;

    public AccountService(AccountRepo accountRepo, ChannelRepo channelRepo, EdgeNodeRepo edgeNodeRepo) {
        super(accountRepo, accountRepo, Account.class, Account::setId,
                "id", "accountNumber", "accountUsername", "relateChannel", "relateEdgeNode", "accountDesc");
        this.accountRepo = accountRepo;
        this.channelRepo = channelRepo;
        this.edgeNodeRepo = edgeNodeRepo;
    }

    @Override
    @Transactional
    public Account create(Account account) {
        validate(account, null);
        return super.create(account);
    }

    @Override
    @Transactional
    public Account update(Integer id, Account account) {
        validate(account, id);
        return super.update(id, account);
    }

    @Override
    protected Account merge(Account current, Account replacement) {
        if (replacement.getAccountPassword() == null || replacement.getAccountPassword().isBlank()) {
            replacement.setAccountPassword(current.getAccountPassword());
        }
        return replacement;
    }

    private void validate(Account account, Integer id) {
        if (account.getAccountNumber() == null || account.getAccountNumber().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "账号不能为空");
        }
        boolean duplicate = id == null
                ? accountRepo.existsByAccountNumber(account.getAccountNumber())
                : accountRepo.existsByAccountNumberAndIdNot(account.getAccountNumber(), id);
        if (duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "账号已存在");
        }
        if (account.getRelateChannel() == null || !channelRepo.existsById(account.getRelateChannel())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "关联渠道不存在");
        }
        if (account.getRelateEdgeNode() == null || !edgeNodeRepo.existsById(account.getRelateEdgeNode())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "关联节点不存在");
        }
    }
}
