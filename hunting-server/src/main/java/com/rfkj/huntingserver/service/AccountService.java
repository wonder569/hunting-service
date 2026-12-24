package com.rfkj.huntingserver.service;

import com.rfkj.huntingcommon.ResourceKeys;
import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class AccountService {

    private final AccountRepo accountRepo;
    private final ChannelRepo channelRepo;
    private final EdgeNodeRepo edgeNodeRepo;

    public AccountService(AccountRepo accountRepo, ChannelRepo channelRepo, EdgeNodeRepo edgeNodeRepo) {
        this.accountRepo = accountRepo;
        this.channelRepo = channelRepo;
        this.edgeNodeRepo = edgeNodeRepo;
    }

    @Transactional(readOnly = true)
    public PageResult<Account> page(Map<String, String> params) {
        String accountNumber = PageSupport.text(params, "accountNumber");
        String accountUsername = PageSupport.text(params, "accountUsername");
        Integer relateChannel = PageSupport.integer(params, "relateChannel");
        Integer relateEdgeNode = PageSupport.integer(params, "relateEdgeNode");
        Specification<Account> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("accountNumber"), accountNumber);
            PageSupport.addLike(cb, predicates, root.get("accountUsername"), accountUsername);
            if (relateChannel != null) {
                predicates.add(cb.equal(root.get("relateChannel"), relateChannel));
            }
            if (relateEdgeNode != null) {
                predicates.add(cb.equal(root.get("relateEdgeNode"), relateEdgeNode));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        return PageSupport.pageResult(accountRepo.findAll(spec, PageSupport.pageRequest(params)));
    }

    @Transactional(readOnly = true)
    public Account findById(Integer id) {
        return accountRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("账号不存在，可能已被删除"));
    }

    @Transactional
    public Account create(Account input) {
        validate(input);
        input.setId(null);
        input.setAccountNumber(input.getAccountNumber().trim());
        if (accountRepo.existsByAccountNumberAndRelateChannel(input.getAccountNumber(), input.getRelateChannel())) {
            throw ApiException.conflict("账号已存在：" + input.getAccountNumber());
        }
        return accountRepo.save(input);
    }

    @Transactional
    public Account update(Integer id, Account input) {
        Account existing = findById(id);
        validate(input);
        String accountNumber = input.getAccountNumber().trim();
        String existingAccountNumber = existing.getAccountNumber() == null
                ? "" : existing.getAccountNumber().trim();
        if (!accountNumber.equals(existingAccountNumber)) {
            throw ApiException.conflict("账号创建后不可修改，请删除后重建");
        }
        if (!java.util.Objects.equals(existing.getRelateChannel(), input.getRelateChannel())) {
            throw ApiException.conflict("渠道属于账号资源身份，创建后不可修改，请重建账号记录");
        }
        existing.setAccountUsername(input.getAccountUsername());
        existing.setAccountDesc(input.getAccountDesc());
        existing.setRelateChannel(input.getRelateChannel());
        existing.setRelateEdgeNode(input.getRelateEdgeNode());
        if (input.getChatProps() != null) {
            existing.setChatProps(input.getChatProps());
        }
        if (input.getAccountPassword() != null && !input.getAccountPassword().isBlank()) {
            existing.setAccountPassword(input.getAccountPassword());
        }
        return accountRepo.save(existing);
    }

    @Transactional
    public void delete(Integer id) {
        Account existing = findById(id);
        accountRepo.delete(existing);
    }

    private void validate(Account input) {
        if (input == null) {
            throw ApiException.badRequest("账号信息不能为空");
        }
        String number = input.getAccountNumber() == null ? "" : input.getAccountNumber().trim();
        if (number.isEmpty()) {
            throw ApiException.badRequest("账号不能为空");
        }
        if (!number.matches("[0-9]{1,32}")) {
            throw ApiException.badRequest("账号必须为手机号数字串，最长32位，不允许空格、加号或横线");
        }
        if (input.getRelateChannel() == null) {
            throw ApiException.badRequest("关联渠道不能为空");
        }
        var channel = channelRepo.findById(input.getRelateChannel())
                .orElseThrow(() -> ApiException.badRequest("关联渠道不存在"));
        try {
            // 账号 + 渠道必须能生成合法的资源键（节点 Profile 目录与服务端 MCP 缓存共用同一规则）
            ResourceKeys.profileKey(number, channel.getChannelUrl());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        if (input.getRelateEdgeNode() == null) {
            throw ApiException.badRequest("关联节点不能为空");
        }
        if (!edgeNodeRepo.existsById(input.getRelateEdgeNode())) {
            throw ApiException.badRequest("关联节点不存在");
        }
    }
}
