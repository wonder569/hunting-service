package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Channel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface ChannelRepo extends JpaRepository<Channel, Integer>, JpaSpecificationExecutor<Channel> {
    List<Channel> findByChannelUrlOrChannelNameOrderByIdAsc(String channelUrl, String channelName);
}
