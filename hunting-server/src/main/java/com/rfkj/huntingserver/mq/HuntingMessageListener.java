package com.rfkj.huntingserver.mq;

import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.consumer.MessageListener;
import org.apache.rocketmq.client.apis.message.MessageView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class HuntingMessageListener implements MessageListener {
    private static final Logger log = LoggerFactory.getLogger(HuntingMessageListener.class);
    private final HuntingMessageHandler handler;
    public HuntingMessageListener(HuntingMessageHandler handler) { this.handler = handler; }
    @Override public ConsumeResult consume(MessageView view) {
        try {
            handler.handle(HuntingMessage.from(view));
            return ConsumeResult.SUCCESS;
        } catch (Exception e) {
            // Payload/properties may contain candidate PII or credentials; never print them.
            log.warn("RocketMQ 消费失败，将重投: messageId={}, topic={}, attempt={}, errorType={}",
                    view.getMessageId(), view.getTopic(), view.getDeliveryAttempt(), e.getClass().getSimpleName());
            return ConsumeResult.FAILURE;
        }
    }
}
