package com.rfkj.huntingserver.scheduling;

import org.quartz.*;
import org.springframework.context.ApplicationContext;

@DisallowConcurrentExecution
public class GroovyQuartzJob implements Job {
    @Override public void execute(JobExecutionContext context) throws JobExecutionException {
        try {
            var app = (ApplicationContext) context.getScheduler().getContext().get("applicationContext");
            app.getBean(ScheduledTaskExecutor.class).execute(
                    Integer.valueOf(context.getJobDetail().getKey().getName()),
                    context.getMergedJobDataMap().getBooleanValue("manual"));
        } catch (Exception e) { throw new JobExecutionException(e, false); }
    }
}
