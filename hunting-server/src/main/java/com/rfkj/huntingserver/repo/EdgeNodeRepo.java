package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.EdgeNode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

public interface EdgeNodeRepo extends JpaRepository<EdgeNode, Integer>, JpaSpecificationExecutor<EdgeNode> {
    boolean existsByApiKey(String apiKey);

    boolean existsByApiKeyAndIdNot(String apiKey, Integer id);

    EdgeNode findFirstByNodeName(String nodeName);

    /**
     * 记录节点最后活跃时间：服务端每次成功与节点通信（工具调用、工具清单、健康检查）后回写。
     * 只向前推进，避免并发的旧时间戳把新值盖回去；节点不存在时返回 0。
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("update EdgeNode n set n.lastActiveTime = :now "
            + "where n.id = :id and (n.lastActiveTime is null or n.lastActiveTime <= :now)")
    int touchLastActive(@Param("id") Integer id, @Param("now") Date now);
}