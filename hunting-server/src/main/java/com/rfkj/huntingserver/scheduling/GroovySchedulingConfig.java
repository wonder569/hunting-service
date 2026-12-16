package com.rfkj.huntingserver.scheduling;

import org.springframework.boot.quartz.autoconfigure.SchedulerFactoryBeanCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class GroovySchedulingConfig {

    @Bean
    SchedulerFactoryBeanCustomizer groovySchedulerContext() {
        return factory -> factory.setApplicationContextSchedulerContextKey("applicationContext");
    }
}
