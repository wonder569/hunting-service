package com.rfkj.huntingserver.mq;

import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.rocketmq", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RocketMqConfiguration {
    @Bean
    @ConditionalOnMissingBean(HuntingMessageHandler.class)
    HuntingMessageHandler talentHuntingMessageHandler(RocketMqInboxRepo inbox, RocketMqProperties properties,
            com.rfkj.huntingserver.repo.TaskRepo tasks, org.springframework.transaction.PlatformTransactionManager manager) {
        return new TalentHuntingMessageHandler(inbox, tasks, properties,
                new org.springframework.transaction.support.TransactionTemplate(manager));
    }
    @Bean
    RocketMqGrpcClient rocketMqGrpcClient(RocketMqProperties properties, HuntingMessageHandler handler) {
        return new RocketMqGrpcClient(properties, handler, ClientServiceProvider.loadService());
    }
    @Bean
    HuntingMessageProducer huntingMessageProducer(RocketMqGrpcClient client) { return new HuntingMessageProducer(client); }
}
