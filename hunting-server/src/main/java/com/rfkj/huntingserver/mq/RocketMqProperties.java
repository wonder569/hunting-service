package com.rfkj.huntingserver.mq;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.rocketmq")
public class RocketMqProperties {
    private boolean enabled = true;
    private String endpoints;
    private String topic;
    private String requestedTag = "requested";
    private String cancelledTag = "cancelled";
    private String consumerGroup;

    public String getRequestedTag() { return requestedTag; }
    public void setRequestedTag(String requestedTag) { this.requestedTag = requestedTag; }
    public String getCancelledTag() { return cancelledTag; }
    public void setCancelledTag(String cancelledTag) { this.cancelledTag = cancelledTag; }

    public String subscriptionTags() {
        return requestedTag + " || " + cancelledTag;
    }
    private int requestTimeoutSeconds = 10;
    private int consumptionThreadCount = 5;
    /**
     * Broker 不可达时的重连间隔（秒）。
     */
    private int reconnectIntervalSeconds = 15;
    private String accessKey;
    private String secretKey;

    public void validate() {
        if (endpoints == null || endpoints.isBlank()) throw new IllegalArgumentException("app.rocketmq.endpoints 必填（Proxy gRPC 地址）");
        if (topic == null || topic.isBlank()) throw new IllegalArgumentException("app.rocketmq.topic 必填");
        if (!validTag(requestedTag) || !validTag(cancelledTag) || requestedTag.equals(cancelledTag)) {
            throw new IllegalArgumentException("RocketMQ requested-tag 和 cancelled-tag 必须是不同的单个 TAG");
        }
        if (consumerGroup == null || consumerGroup.isBlank()) throw new IllegalArgumentException("app.rocketmq.consumer-group 必填");
        if (requestTimeoutSeconds < 1 || consumptionThreadCount < 1 || reconnectIntervalSeconds < 1) throw new IllegalArgumentException("RocketMQ 超时、消费线程数和重连间隔必须大于 0");
        if (hasText(accessKey) != hasText(secretKey)) throw new IllegalArgumentException("RocketMQ access-key 和 secret-key 必须同时配置");
    }

    private boolean validTag(String value) {
        return value != null && value.matches("[^\\s|*]+");
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public RocketMqProperties() {
    }

    public boolean isEnabled() {
        return this.enabled;
    }

    public String getEndpoints() {
        return this.endpoints;
    }

    public String getTopic() {
        return this.topic;
    }

    public String getConsumerGroup() {
        return this.consumerGroup;
    }

    public int getRequestTimeoutSeconds() {
        return this.requestTimeoutSeconds;
    }

    public int getConsumptionThreadCount() {
        return this.consumptionThreadCount;
    }

    /**
     * Broker 不可达时的重连间隔（秒）。
     */
    public int getReconnectIntervalSeconds() {
        return this.reconnectIntervalSeconds;
    }

    public String getAccessKey() {
        return this.accessKey;
    }

    public String getSecretKey() {
        return this.secretKey;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setEndpoints(String endpoints) {
        this.endpoints = endpoints;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public void setConsumerGroup(String consumerGroup) {
        this.consumerGroup = consumerGroup;
    }

    public void setRequestTimeoutSeconds(int requestTimeoutSeconds) {
        this.requestTimeoutSeconds = requestTimeoutSeconds;
    }

    public void setConsumptionThreadCount(int consumptionThreadCount) {
        this.consumptionThreadCount = consumptionThreadCount;
    }

    /**
     * Broker 不可达时的重连间隔（秒）。
     */
    public void setReconnectIntervalSeconds(int reconnectIntervalSeconds) {
        this.reconnectIntervalSeconds = reconnectIntervalSeconds;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof RocketMqProperties)) return false;
        RocketMqProperties other = (RocketMqProperties) o;
        if (!other.canEqual((Object) this)) return false;
        if (this.isEnabled() != other.isEnabled()) return false;
        if (this.getRequestTimeoutSeconds() != other.getRequestTimeoutSeconds()) return false;
        if (this.getConsumptionThreadCount() != other.getConsumptionThreadCount()) return false;
        if (!java.util.Objects.equals(requestedTag, other.requestedTag)
                || !java.util.Objects.equals(cancelledTag, other.cancelledTag)) return false;
        if (this.getReconnectIntervalSeconds() != other.getReconnectIntervalSeconds()) return false;
        Object this$endpoints = this.getEndpoints();
        Object other$endpoints = other.getEndpoints();
        if (this$endpoints == null ? other$endpoints != null : !this$endpoints.equals(other$endpoints)) return false;
        Object this$topic = this.getTopic();
        Object other$topic = other.getTopic();
        if (this$topic == null ? other$topic != null : !this$topic.equals(other$topic)) return false;
        Object this$consumerGroup = this.getConsumerGroup();
        Object other$consumerGroup = other.getConsumerGroup();
        if (this$consumerGroup == null ? other$consumerGroup != null : !this$consumerGroup.equals(other$consumerGroup)) return false;
        Object this$accessKey = this.getAccessKey();
        Object other$accessKey = other.getAccessKey();
        if (this$accessKey == null ? other$accessKey != null : !this$accessKey.equals(other$accessKey)) return false;
        Object this$secretKey = this.getSecretKey();
        Object other$secretKey = other.getSecretKey();
        if (this$secretKey == null ? other$secretKey != null : !this$secretKey.equals(other$secretKey)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof RocketMqProperties;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        result = result * PRIME + (this.isEnabled() ? 79 : 97);
        result = result * PRIME + this.getRequestTimeoutSeconds();
        result = result * PRIME + this.getConsumptionThreadCount();
        result = result * PRIME + java.util.Objects.hash(requestedTag, cancelledTag);
        result = result * PRIME + this.getReconnectIntervalSeconds();
        Object $endpoints = this.getEndpoints();
        result = result * PRIME + ($endpoints == null ? 43 : $endpoints.hashCode());
        Object $topic = this.getTopic();
        result = result * PRIME + ($topic == null ? 43 : $topic.hashCode());
        Object $consumerGroup = this.getConsumerGroup();
        result = result * PRIME + ($consumerGroup == null ? 43 : $consumerGroup.hashCode());
        Object $accessKey = this.getAccessKey();
        result = result * PRIME + ($accessKey == null ? 43 : $accessKey.hashCode());
        Object $secretKey = this.getSecretKey();
        result = result * PRIME + ($secretKey == null ? 43 : $secretKey.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "RocketMqProperties(enabled=" + this.isEnabled() + ", endpoints=" + this.getEndpoints() + ", topic=" + this.getTopic() + ", consumerGroup=" + this.getConsumerGroup() + ", requestTimeoutSeconds=" + this.getRequestTimeoutSeconds() + ", consumptionThreadCount=" + this.getConsumptionThreadCount() + ", reconnectIntervalSeconds=" + this.getReconnectIntervalSeconds() + ", accessKey=" + this.getAccessKey() + ", secretKey=" + this.getSecretKey() + ")";
    }
}
