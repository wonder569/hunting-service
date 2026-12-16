package com.rfkj.huntingserver.mq;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.rocketmq")
public class RocketMqProperties {
    private boolean enabled = true;
    private String endpoints;
    private String topic;
    private String consumerGroup;
    private int requestTimeoutSeconds = 10;
    private int consumptionThreadCount = 5;
    /** Broker 不可达时的重连间隔（秒）。 */
    private int reconnectIntervalSeconds = 15;
    private String accessKey;
    private String secretKey;
    public void validate() {
        if (endpoints == null || endpoints.isBlank()) throw new IllegalArgumentException("app.rocketmq.endpoints 必填（Proxy gRPC 地址）");
        if (topic == null || topic.isBlank()) throw new IllegalArgumentException("app.rocketmq.topic 必填");
        if (consumerGroup == null || consumerGroup.isBlank()) throw new IllegalArgumentException("app.rocketmq.consumer-group 必填");
        if (requestTimeoutSeconds < 1 || consumptionThreadCount < 1 || reconnectIntervalSeconds < 1)
            throw new IllegalArgumentException("RocketMQ 超时、消费线程数和重连间隔必须大于 0");
        if (hasText(accessKey) != hasText(secretKey)) throw new IllegalArgumentException("RocketMQ access-key 和 secret-key 必须同时配置");
    }
    private boolean hasText(String value) { return value != null && !value.isBlank(); }
}
