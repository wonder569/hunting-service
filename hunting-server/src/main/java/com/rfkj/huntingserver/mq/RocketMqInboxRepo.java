package com.rfkj.huntingserver.mq;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RocketMqInboxRepo extends JpaRepository<RocketMqInboxMessage, Long> {
    boolean existsByDedupKey(String dedupKey);
}
