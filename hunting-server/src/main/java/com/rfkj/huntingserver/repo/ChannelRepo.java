package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Channel;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Map;


public interface ChannelRepo extends JpaRepository<Channel, Integer>, JpaSpecificationExecutor<Channel> {



}
