package com.rfkj.huntingserver.mq;

import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.producer.SendReceipt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;

/** Internal publishing API. Sending to the configured topic may be consumed by this service. */
public class HuntingMessageProducer {
    private final RocketMqGrpcClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    public HuntingMessageProducer(RocketMqGrpcClient client) { this.client = client; }
    public SendReceipt send(String body, String tag, String key) throws ClientException {
        if (body == null) throw new IllegalArgumentException("消息体不能为空");
        return client.send(body.getBytes(StandardCharsets.UTF_8), tag, key);
    }
    public SendReceipt sendJson(Object payload, String tag, String key) throws Exception {
        if (payload == null) throw new IllegalArgumentException("消息体不能为空");
        return client.send(mapper.writeValueAsBytes(payload), tag, key);
    }
}
