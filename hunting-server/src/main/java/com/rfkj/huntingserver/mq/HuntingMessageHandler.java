package com.rfkj.huntingserver.mq;

/** Return only after durable processing; throw to request broker redelivery. Implementations must be idempotent. */
@FunctionalInterface
public interface HuntingMessageHandler {
    void handle(HuntingMessage message) throws Exception;
}
