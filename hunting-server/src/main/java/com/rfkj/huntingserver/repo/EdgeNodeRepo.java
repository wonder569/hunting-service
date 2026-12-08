package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.EdgeNode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface EdgeNodeRepo extends JpaRepository<EdgeNode, Integer>, JpaSpecificationExecutor<EdgeNode> {
}
