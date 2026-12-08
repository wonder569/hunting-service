package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Channel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ChannelRepo extends JpaRepository<Channel, Integer>, JpaSpecificationExecutor<Channel> {
}
