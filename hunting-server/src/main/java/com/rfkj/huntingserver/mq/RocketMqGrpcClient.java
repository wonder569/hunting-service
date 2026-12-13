package com.rfkj.huntingserver.mq;

import org.apache.rocketmq.client.apis.*;
import org.apache.rocketmq.client.apis.consumer.*;
import org.apache.rocketmq.client.apis.message.Message;
import org.apache.rocketmq.client.apis.producer.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/** RocketMQ 5 native gRPC client. Endpoints target the Proxy, never the NameServer. */
public class RocketMqGrpcClient implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(RocketMqGrpcClient.class);
    private final RocketMqProperties properties;
    private final HuntingMessageHandler handler;
    private final ClientServiceProvider provider;
    private volatile boolean running;
    private PushConsumer consumer;
    private Producer producer;
    public RocketMqGrpcClient(RocketMqProperties properties, HuntingMessageHandler handler, ClientServiceProvider provider) {
        this.properties = properties; this.handler = handler; this.provider = provider;
    }
    ClientConfiguration configuration() {
        properties.validate();
        var builder = ClientConfiguration.newBuilder().setEndpoints(properties.getEndpoints())
                .setRequestTimeout(Duration.ofSeconds(properties.getRequestTimeoutSeconds()));
        if (properties.getAccessKey() != null && !properties.getAccessKey().isBlank())
            builder.setCredentialProvider(new StaticSessionCredentialsProvider(properties.getAccessKey(), properties.getSecretKey()));
        return builder.build();
    }
    @Override public synchronized void start() {
        if (running) return;
        try {
            consumer = provider.newPushConsumerBuilder().setClientConfiguration(configuration())
                    .setConsumerGroup(properties.getConsumerGroup())
                    .setSubscriptionExpressions(Map.of(properties.getTopic(), new FilterExpression("*", FilterExpressionType.TAG)))
                    .setConsumptionThreadCount(properties.getConsumptionThreadCount())
                    .setMessageListener(new HuntingMessageListener(handler)).build();
            running = true;
            log.info("RocketMQ gRPC 消费者已启动: endpoint={}, topic={}, group={}, threads={}",
                    properties.getEndpoints(), properties.getTopic(), properties.getConsumerGroup(), properties.getConsumptionThreadCount());
        } catch (ClientException e) {
            throw new IllegalStateException("RocketMQ gRPC 启动失败，请检查 Proxy、Topic、Consumer Group 和 ACL", e);
        }
    }
    public synchronized SendReceipt send(byte[] body, String tag, String key) throws ClientException {
        if (!running) throw new IllegalStateException("RocketMQ 客户端未启动或已关闭");
        if (body == null || body.length == 0) throw new IllegalArgumentException("消息体不能为空");
        if (producer == null) producer = provider.newProducerBuilder().setClientConfiguration(configuration())
                .setTopics(properties.getTopic()).build();
        var builder = provider.newMessageBuilder().setTopic(properties.getTopic()).setBody(body.clone());
        if (tag != null && !tag.isBlank()) builder.setTag(tag);
        if (key != null && !key.isBlank()) builder.setKeys(key);
        Message message = builder.build();
        return producer.send(message);
    }
    @Override public synchronized void stop() {
        running = false;
        if (consumer != null) {
            try { consumer.close(); } catch (IOException e) { log.warn("关闭 RocketMQ Consumer 失败: {}", e.getClass().getSimpleName()); }
            consumer = null;
        }
        if (producer != null) {
            try { producer.close(); } catch (IOException e) { log.warn("关闭 RocketMQ Producer 失败: {}", e.getClass().getSimpleName()); }
            producer = null;
        }
    }
    @Override public boolean isRunning() { return running; }
    @Override public boolean isAutoStartup() { return true; }
    // Start after persistence initialization; stop before persistence infrastructure is destroyed.
    @Override public int getPhase() { return Integer.MAX_VALUE - 100; }
}
