package com.rfkj.huntingserver.mq;

import org.apache.rocketmq.client.apis.message.MessageView;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

/** Immutable metadata with a defensive copy of the binary payload. */
public record HuntingMessage(String messageId, String topic, String tag, List<String> keys,
                             Map<String, String> properties, byte[] body, int deliveryAttempt) {
    public HuntingMessage {
        keys = List.copyOf(keys); properties = Map.copyOf(properties); body = body.clone();
    }
    @Override public byte[] body() { return body.clone(); }
    public static HuntingMessage from(MessageView view) {
        ByteBuffer buffer = view.getBody().duplicate();
        byte[] bytes = new byte[buffer.remaining()]; buffer.get(bytes);
        return new HuntingMessage(view.getMessageId().toString(), view.getTopic(), view.getTag().orElse(null),
                List.copyOf(view.getKeys()), view.getProperties(), bytes, view.getDeliveryAttempt());
    }
}
