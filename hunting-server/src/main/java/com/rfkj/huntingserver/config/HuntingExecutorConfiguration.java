package com.rfkj.huntingserver.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

@Configuration
public class HuntingExecutorConfiguration {

    @Bean("huntingTaskExecutor")
    public ThreadPoolTaskExecutor huntingTaskExecutor(
            @Value("${app.hunting.executor.pool-size:4}") int poolSize,
            @Value("${app.hunting.executor.queue-capacity:100}") int queueCapacity) {
        if (poolSize < 1) {
            throw new IllegalArgumentException("Hunting executor pool size must be at least 1");
        }
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("Hunting executor queue capacity must be at least 1");
        }

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(poolSize);
        executor.setMaxPoolSize(poolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("hunting-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }
}
