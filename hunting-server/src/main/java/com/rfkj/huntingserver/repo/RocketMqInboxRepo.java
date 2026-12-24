package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.RocketMqInboxMessage;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RocketMqInboxRepo extends JpaRepository<RocketMqInboxMessage, Long> {
    boolean existsByDedupKey(String dedupKey);
}
