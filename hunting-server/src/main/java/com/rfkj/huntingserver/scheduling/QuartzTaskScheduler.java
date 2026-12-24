package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.ScheduledTask;
import com.rfkj.huntingserver.repo.ScheduledTaskRepo;

import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;
import java.util.TimeZone;

/**
 * 把数据库中的 Groovy 定时任务同步到 Quartz。
 * 数据库是事实源，Quartz Job 只为这些任务提供持久化调度。
 */
@Service
public class QuartzTaskScheduler {

    public static final String GROUP = "user-groovy-tasks";

    private static final Logger log = LoggerFactory.getLogger(QuartzTaskScheduler.class);

    private final Scheduler scheduler;
    private final ScheduledTaskRepo tasks;

    public QuartzTaskScheduler(Scheduler scheduler, ScheduledTaskRepo tasks) {
        this.scheduler = scheduler;
        this.tasks = tasks;
    }

    static JobKey jobKey(Integer id) {
        return new JobKey(String.valueOf(id), GROUP);
    }

    static TriggerKey triggerKey(Integer id) {
        return new TriggerKey(String.valueOf(id), GROUP);
    }

    public synchronized void sync(ScheduledTask task) throws SchedulerException {
        JobKey key = jobKey(task.getId());
        if (!scheduler.checkExists(key)) {
            scheduler.addJob(JobBuilder.newJob(GroovyQuartzJob.class)
                    .withIdentity(key)
                    .storeDurably()
                    .usingJobData("manual", false)
                    .build(), false);
        }

        TriggerKey triggerKey = triggerKey(task.getId());
        if (!task.isEnabled()) {
            if (scheduler.checkExists(triggerKey)) {
                scheduler.unscheduleJob(triggerKey);
            }
            return;
        }

        Trigger previous = scheduler.getTrigger(triggerKey);
        if (previous instanceof CronTrigger cron
                && cron.getCronExpression().equals(task.getCronExpression())
                && cron.getTimeZone().getID().equals(task.getTimeZone())) {
            return;
        }

        CronScheduleBuilder schedule = CronScheduleBuilder.cronSchedule(task.getCronExpression())
                .inTimeZone(TimeZone.getTimeZone(task.getTimeZone()))
                .withMisfireHandlingInstructionDoNothing();
        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerKey)
                .forJob(key)
                .withSchedule(schedule)
                .build();
        if (previous == null) {
            scheduler.scheduleJob(trigger);
        } else {
            scheduler.rescheduleJob(triggerKey, trigger);
        }
    }

    public synchronized void remove(Integer id) throws SchedulerException {
        scheduler.deleteJob(jobKey(id));
    }

    public synchronized void runNow(ScheduledTask task) throws SchedulerException {
        sync(task);
        JobDataMap data = new JobDataMap();
        data.put("manual", true);
        scheduler.triggerJob(jobKey(task.getId()), data);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        reconcile();
    }

    @Scheduled(fixedDelayString = "${app.scheduler.reconcile-interval-ms:30000}",
            initialDelayString = "${app.scheduler.reconcile-initial-delay-ms:30000}")
    public synchronized void reconcile() {
        try {
            Set<Integer> expected = new HashSet<>();
            for (ScheduledTask task : tasks.findAll()) {
                expected.add(task.getId());
                try {
                    sync(task);
                } catch (Exception e) {
                    log.error("同步定时任务失败 id={}", task.getId(), e);
                }
            }
            for (JobKey key : scheduler.getJobKeys(GroupMatcher.jobGroupEquals(GROUP))) {
                Integer id;
                try {
                    id = Integer.valueOf(key.getName());
                } catch (NumberFormatException e) {
                    log.warn("忽略无法识别的 Quartz 任务 key: {}", key);
                    continue;
                }
                if (!expected.contains(id)) {
                    scheduler.deleteJob(key);
                }
            }
        } catch (Exception e) {
            log.error("定时任务对账失败", e);
        }
    }
}
