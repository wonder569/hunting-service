package com.rfkj.huntingserver.scheduling;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.context.ApplicationContext;

@DisallowConcurrentExecution
public class GroovyQuartzJob implements Job {

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        try {
            Object applicationContext = context.getScheduler().getContext().get("applicationContext");
            if (!(applicationContext instanceof ApplicationContext app)) {
                throw new IllegalStateException("Quartz SchedulerContext 中缺少 applicationContext");
            }
            ScheduledTaskExecutor executor = app.getBean(ScheduledTaskExecutor.class);
            executor.execute(
                    Integer.valueOf(context.getJobDetail().getKey().getName()),
                    context.getMergedJobDataMap().getBooleanValue("manual"));
        } catch (Exception e) {
            throw new JobExecutionException(e, false);
        }
    }
}
