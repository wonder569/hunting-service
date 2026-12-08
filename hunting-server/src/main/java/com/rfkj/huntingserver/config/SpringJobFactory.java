package com.rfkj.huntingserver.config;

import org.quartz.spi.TriggerFiredBundle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.scheduling.quartz.AdaptableJobFactory;
import org.springframework.stereotype.Component;

@Component
public class SpringJobFactory extends AdaptableJobFactory {

    @Autowired
    private AutowireCapableBeanFactory autowireCapableBeanFactory;

    @Override
    protected Object createJobInstance(TriggerFiredBundle bundle) throws Exception {
        // 1. 调用父类方法创建 Job 实例
        Object jobInstance = super.createJobInstance(bundle);
        // 2. 关键步骤：让 Spring 对该实例进行依赖注入
        autowireCapableBeanFactory.autowireBean(jobInstance);
        return jobInstance;
    }
}