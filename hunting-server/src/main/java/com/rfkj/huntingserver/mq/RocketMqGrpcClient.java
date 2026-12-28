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
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * RocketMQ 5 native gRPC client. Endpoints target the Proxy, never the NameServer.
 *
 * <p>连接放在后台线程执行：Broker 不可达时应用仍可正常启动，恢复后自动重试连接。
 */
public class RocketMqGrpcClient implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(RocketMqGrpcClient.class);
    private final RocketMqProperties properties;
    private final HuntingMessageHandler handler;
    private final ClientServiceProvider provider;

    private volatile boolean running;
    private volatile boolean connected;
    private volatile String lastError;
    private PushConsumer consumer;
    private Producer producer;
    private ScheduledExecutorService connector;
    private ScheduledFuture<?> retryTask;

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
        running = true;
        connector = Executors.newSingleThreadScheduledExecutor(r -> {
            var thread = new Thread(r, "rocketmq-grpc-connector");
            thread.setDaemon(true);
            return thread;
        });
        // 首轮立即连接，失败后按固定间隔重试；任务内部捕获全部异常，否则调度会被取消。
        retryTask = connector.scheduleWithFixedDelay(this::connectOnce, 0,
                properties.getReconnectIntervalSeconds(), TimeUnit.SECONDS);
        log.info("RocketMQ gRPC 客户端已启动后台连接任务: endpoint={}, topic={}, group={}, retry={}s",
                properties.getEndpoints(), properties.getTopic(), properties.getConsumerGroup(),
                properties.getReconnectIntervalSeconds());
    }

    /** 后台连接任务，可被测试同步调用。 */
    void connectOnce() {
        synchronized (this) {
            // 已连接时直接返回：PushConsumer 自身负责长连接与内部重连，重复 build 会泄漏旧实例的连接与线程。
            if (!running || connected) return;
        }
        PushConsumer created = null;
        PushConsumer previous = null;
        try {
            created = provider.newPushConsumerBuilder().setClientConfiguration(configuration())
                    .setConsumerGroup(properties.getConsumerGroup())
                    .setSubscriptionExpressions(Map.of(properties.getTopic(),
                            new FilterExpression(properties.subscriptionTags(), FilterExpressionType.TAG)))
                    .setConsumptionThreadCount(properties.getConsumptionThreadCount())
                    .setMessageListener(new HuntingMessageListener(handler)).build();
            synchronized (this) {
                if (!running) { closeQuietly(created); return; }
                previous = consumer;
                consumer = created;
                created = null;
                connected = true;
            }
            if (previous != null) closeQuietly(previous);
            if (lastError == null) {
                log.info("RocketMQ gRPC 消费者已连接: endpoint={}, topic={}, group={}, threads={}",
                        properties.getEndpoints(), properties.getTopic(), properties.getConsumerGroup(),
                        properties.getConsumptionThreadCount());
            } else {
                log.info("RocketMQ gRPC 消费者已恢复连接: endpoint={}, topic={}, group={}",
                        properties.getEndpoints(), properties.getTopic(), properties.getConsumerGroup());
            }
            lastError = null;
        } catch (Exception e) {
            // 连接失败只记录日志，不向上抛，避免 ApplicationContext 启动失败或重试调度被取消。
            if (created != null) closeQuietly(created);
            String message = rootMessage(e);
            if (!message.equals(lastError)) {
                log.warn("RocketMQ gRPC 连接失败，{} 秒后重试: {}", properties.getReconnectIntervalSeconds(), message);
                lastError = message;
            }
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) current = current.getCause();
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    public synchronized SendReceipt send(byte[] body, String tag, String key) throws ClientException {
        if (!running) throw new IllegalStateException("RocketMQ 客户端未启动或已关闭");
        if (!connected) throw new IllegalStateException("RocketMQ 客户端尚未连接，后台正在重试");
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
        connected = false;
        if (retryTask != null) { retryTask.cancel(false); retryTask = null; }
        if (connector != null) { connector.shutdownNow(); connector = null; }
        if (consumer != null) { closeQuietly(consumer); consumer = null; }
        if (producer != null) {
            try { producer.close(); } catch (IOException e) { log.warn("关闭 RocketMQ Producer 失败: {}", e.getClass().getSimpleName()); }
            producer = null;
        }
    }

    private static void closeQuietly(PushConsumer consumer) {
        try { consumer.close(); } catch (IOException e) { log.warn("关闭 RocketMQ Consumer 失败: {}", e.getClass().getSimpleName()); }
    }

    @Override public boolean isRunning() { return running; }
    /** 是否已真正连上 Broker，可用于监控或发送前置检查。 */
    public boolean isConnected() { return connected; }
    @Override public boolean isAutoStartup() { return true; }
    // Start after persistence initialization; stop before persistence infrastructure is destroyed.
    @Override public int getPhase() { return Integer.MAX_VALUE - 100; }
}
