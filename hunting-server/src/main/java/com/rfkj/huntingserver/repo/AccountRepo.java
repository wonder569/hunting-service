package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Account;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AccountRepo extends JpaRepository<Account, Integer>, JpaSpecificationExecutor<Account> {

    boolean existsByAccountNumber(String accountNumber);

    boolean existsByAccountNumberAndIdNot(String accountNumber, Integer id);

    boolean existsByRelateChannel(Integer channelId);

    boolean existsByRelateEdgeNode(Integer edgeNodeId);
}
