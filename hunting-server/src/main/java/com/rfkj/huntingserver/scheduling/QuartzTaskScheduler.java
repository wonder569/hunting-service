package com.rfkj.huntingserver.scheduling;

import org.quartz.*;
import org.quartz.impl.matchers.GroupMatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class QuartzTaskScheduler {
    static final String GROUP = "database-groovy";
    private static final Logger log = LoggerFactory.getLogger(QuartzTaskScheduler.class);
    private final Scheduler scheduler;
    private final ScheduledTaskRepo tasks;
    public QuartzTaskScheduler(Scheduler scheduler, ScheduledTaskRepo tasks) { this.scheduler = scheduler; this.tasks = tasks; }
    static JobKey key(Integer id) { return new JobKey(id.toString(), GROUP); }
    static TriggerKey triggerKey(Integer id) { return new TriggerKey(id.toString(), GROUP); }
    public synchronized void sync(ScheduledGroovyTask task) throws SchedulerException {
        JobKey key = key(task.getId());
        if (!scheduler.checkExists(key)) {
            scheduler.addJob(JobBuilder.newJob(GroovyQuartzJob.class).withIdentity(key).storeDurably()
                    .usingJobData("manual", false).build(), false);
        }
        TriggerKey triggerKey = triggerKey(task.getId());
        if (!task.isEnabled()) { scheduler.unscheduleJob(triggerKey); return; }
        var previous = scheduler.getTrigger(triggerKey);
        if (previous instanceof CronTrigger cron && cron.getCronExpression().equals(task.getCronExpression())
                && cron.getTimeZone().getID().equals(task.getTimeZone())) return;
        var schedule = CronScheduleBuilder.cronSchedule(task.getCronExpression())
                .inTimeZone(TimeZone.getTimeZone(task.getTimeZone())).withMisfireHandlingInstructionDoNothing();
        var trigger = TriggerBuilder.newTrigger().withIdentity(triggerKey).forJob(key).withSchedule(schedule).build();
        if (previous == null) scheduler.scheduleJob(trigger); else scheduler.rescheduleJob(triggerKey, trigger);
    }
    public synchronized void remove(Integer id) throws SchedulerException { scheduler.deleteJob(key(id)); }
    public synchronized void runNow(ScheduledGroovyTask task) throws SchedulerException {
        sync(task);
        JobDataMap data = new JobDataMap(); data.put("manual", true);
        scheduler.triggerJob(key(task.getId()), data);
    }
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() { reconcile(); }
    /** Database is the source of truth; retry failed schedule updates and recover across restarts. */
    @Scheduled(fixedDelayString = "${app.scheduler.reconcile-interval-ms:30000}", initialDelay = 30000)
    public synchronized void reconcile() {
        try {
            Set<JobKey> expected = new HashSet<>();
            for (var task : tasks.findAll()) {
                expected.add(key(task.getId()));
                try { sync(task); } catch (Exception e) { log.error("同步定时任务失败: {}", task.getId(), e); }
            }
            for (JobKey key : scheduler.getJobKeys(GroupMatcher.jobGroupEquals(GROUP)))
                if (!expected.contains(key)) scheduler.deleteJob(key);
        } catch (Exception e) { log.error("定时任务对账失败", e); }
    }
}
