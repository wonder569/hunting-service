package com.rfkj.huntingserver.middleware;

import com.rfkj.huntingserver.service.HuntingCoreService;
import com.rfkj.huntingserver.service.MQService;
import com.rfkj.huntingserver.service.TaskService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.consumer.FilterExpression;
import org.apache.rocketmq.client.apis.consumer.FilterExpressionType;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.message.MessageView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Map;


/**
 * 对接的是Agent-platform 消费
 */
@Component
public class HuntingCustomer {
    private static final Logger logger = LoggerFactory.getLogger(HuntingCustomer.class);
    private static final String REQUESTED_EVENT_TYPE = "talent.hunting.requested";

    private final HuntingCoreService huntingCoreService;
    private final TaskService taskService;
    private final MQService mqService;


    @Value("${app.rocketmq.endpoints}")
    private String endpoints;

    @Value("${app.rocketmq.topic}")
    private String topic;

    @Value("${app.rocketmq.consumer-group}")
    private String consumerGroup;

    @Value("${app.rocketmq.request-timeout-seconds}")
    private int requestTimeoutSeconds;

    @Value("${app.rocketmq.consumption-thread-count}")
    private int consumptionThreadCount;

    private PushConsumer consumer;

    public HuntingCustomer(TaskService taskService,
                           HuntingCoreService huntingCoreService ,
                           MQService mqService
    ) {
        this.taskService = taskService;
        this.huntingCoreService = huntingCoreService;
        this.mqService = mqService;
    }

    @PostConstruct
    public void startConsumer() {
        try {
            ClientConfiguration configuration = ClientConfiguration.newBuilder()
                    .setEndpoints(endpoints)
                    .setRequestTimeout(Duration.ofSeconds(requestTimeoutSeconds))
                    .build();
            consumer = ClientServiceProvider.loadService()
                    .newPushConsumerBuilder()
                    .setClientConfiguration(configuration)
                    .setConsumerGroup(consumerGroup)
                    .setSubscriptionExpressions(Map.of(
                            topic,
                            new FilterExpression("requested || cancelled", FilterExpressionType.TAG)))
                    .setConsumptionThreadCount(consumptionThreadCount)
                    .setMessageListener(mqService::handleHuntingMQMsg)
                    .build();
            logger.info("RocketMQ consumer started for topic={}, group={}", topic, consumerGroup);
        } catch (Exception exception) {
            throw new IllegalStateException("Could not initialize the RocketMQ task consumer", exception);
        }
    }

    @PreDestroy
    public void stopConsumer() {
        if (consumer == null) {
            return;
        }
        try {
            consumer.close();
        } catch (IOException exception) {
            logger.error("Could not close the RocketMQ task consumer cleanly", exception);
        }
    }
}
