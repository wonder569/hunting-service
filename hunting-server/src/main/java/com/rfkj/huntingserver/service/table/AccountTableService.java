package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.AccountDto;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 账号列表数据源：把渠道/节点 ID 翻译成名称后再交给 DTO。
 */
@Service
@RequiredArgsConstructor
public class AccountTableService extends AbstractTableService<Account, Integer, AccountRepo, AccountDto> {

    private final AccountRepo accountRepo;
    private final ChannelRepo channelRepo;
    private final EdgeNodeRepo edgeNodeRepo;

    @Override
    protected AccountRepo repository() {
        return accountRepo;
    }

    @Override
    protected List<String> searchFields() {
        return List.of("accountNumber", "accountUsername", "accountDesc");
    }

    @Override
    protected Map<String, String> sortableFields() {
        return Map.of(
                "id", "id",
                "accountNumber", "accountNumber",
                "accountUsername", "accountUsername",
                "accountDesc", "accountDesc",
                "chatProps", "chatProps"
        );
    }

    @Override
    protected Map<String, String> filterFields() {
        return Map.of(
                "accountNumber", "accountNumber",
                "accountUsername", "accountUsername",
                "accountDesc", "accountDesc",
                "chatProps", "chatProps"
        );
    }

    @Override
    protected Function<Account, AccountDto> mapper() {
        Map<Integer, String> channelNames = channelRepo.findAll().stream()
                .collect(Collectors.toMap(Channel::getId, Channel::getChannelName, (a, b) -> a));
        Map<Integer, String> nodeNames = edgeNodeRepo.findAll().stream()
                .collect(Collectors.toMap(EdgeNode::getId, EdgeNode::getNodeName, (a, b) -> a));
        return account -> AccountDto.of(account,
                channelNames.get(account.getRelateChannel()),
                nodeNames.get(account.getRelateEdgeNode()));
    }
}
