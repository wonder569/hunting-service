package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.EdgeNode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EdgeNodeRepo extends JpaRepository<EdgeNode, Integer>, JpaSpecificationExecutor<EdgeNode> {
    boolean existsByApiKey(String apiKey);

    boolean existsByApiKeyAndIdNot(String apiKey, Integer id);

    EdgeNode findFirstByNodeName(String nodeName);

    @Query("select ten from Account ta " +
            "left join EdgeNode ten on ta.relateEdgeNode  = ten.id " +
            "left join Channel tc on ta.relateChannel = tc.id " +
            "where tc.channelUrl = :channel and ta.accountNumber = :account")
    EdgeNode findByAccountAndChannel(@Param("account")String account, @Param("channel")String channel);
}
