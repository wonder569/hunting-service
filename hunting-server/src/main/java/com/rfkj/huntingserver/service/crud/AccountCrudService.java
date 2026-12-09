package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.dto.AccountForm;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@Transactional
public class AccountCrudService {

    private final AccountRepo accountRepo;
    private final ChannelRepo channelRepo;
    private final EdgeNodeRepo edgeNodeRepo;

    @Transactional(readOnly = true)
    public AccountForm detail(Integer id) {
        return AccountForm.of(findById(id));
    }

    public AccountForm create(AccountForm form) {
        String number = CrudValidation.requireText(form.accountNumber(), "账号");
        String password = CrudValidation.requireText(form.accountPassword(), "账号密码");
        if (accountRepo.existsByAccountNumber(number)) {
            throw ApiException.conflict("账号已存在：" + number);
        }
        validateRelations(form.relateChannel(), form.relateEdgeNode());
        Account account = new Account();
        apply(account, form, number, password, true);
        return AccountForm.of(accountRepo.save(account));
    }

    public AccountForm update(Integer id, AccountForm form) {
        Account account = findById(id);
        String number = CrudValidation.requireText(form.accountNumber(), "账号");
        if (accountRepo.existsByAccountNumberAndIdNot(number, id)) {
            throw ApiException.conflict("账号已存在：" + number);
        }
        validateRelations(form.relateChannel(), form.relateEdgeNode());
        String password = StringUtils.hasText(form.accountPassword()) ? form.accountPassword().trim() : null;
        apply(account, form, number, password, false);
        return AccountForm.of(accountRepo.save(account));
    }

    public void delete(Integer id) {
        accountRepo.delete(findById(id));
    }

    private Account findById(Integer id) {
        return accountRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("账号不存在，可能已被删除"));
    }

    private void validateRelations(Integer channelId, Integer nodeId) {
        if (channelId != null && !channelRepo.existsById(channelId)) {
            throw ApiException.badRequest("关联渠道不存在");
        }
        if (nodeId != null && !edgeNodeRepo.existsById(nodeId)) {
            throw ApiException.badRequest("关联节点不存在");
        }
    }

    private void apply(Account account, AccountForm form, String number, String password, boolean creating) {
        account.setAccountNumber(number);
        if (password != null) {
            account.setAccountPassword(password);
        } else if (creating) {
            throw ApiException.badRequest("账号密码不能为空");
        }
        account.setAccountUsername(CrudValidation.normalize(form.accountUsername()));
        account.setAccountDesc(CrudValidation.normalize(form.accountDesc()));
        account.setChatProps(CrudValidation.nonNegative(form.chatProps(), 0, "聊天道具数量"));
        account.setRelateChannel(form.relateChannel());
        account.setRelateEdgeNode(form.relateEdgeNode());
    }
}
