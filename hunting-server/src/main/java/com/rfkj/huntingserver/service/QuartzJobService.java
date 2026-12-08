package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.QuartzJobRequest;
import com.rfkj.huntingserver.dto.QuartzJobView;
import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.ObjectAlreadyExistsException;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class QuartzJobService {
    private static final String ALLOWED_PACKAGE = "com.rfkj.huntingserver.quartz";
    private static final Pattern KEY_PART_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private final Scheduler scheduler;

    public QuartzJobService(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    public List<QuartzJobView> listJobs() {
        return withQuartzScheduler(this::listJobsBlocking);
    }

    public QuartzJobView createJob(QuartzJobRequest request) {
        return withQuartzScheduler(() -> createJobBlocking(request));
    }

    public QuartzJobView updateJob(String group, String name, QuartzJobRequest request) {
        return withQuartzScheduler(() -> updateJobBlocking(group, name, request));
    }

    public void pauseJob(String group, String name) {
        updateJob(group, name, scheduler -> scheduler.pauseJob(jobKey(group, name)));
    }

    public void resumeJob(String group, String name) {
        updateJob(group, name, scheduler -> scheduler.resumeJob(jobKey(group, name)));
    }

    public void triggerJob(String group, String name) {
        updateJob(group, name, scheduler -> scheduler.triggerJob(jobKey(group, name)));
    }

    public void deleteJob(String group, String name) {
        updateJob(group, name, scheduler -> scheduler.deleteJob(jobKey(group, name)));
    }

    private void updateJob(String group, String name, SchedulerAction action) {
        withQuartzScheduler(() -> {
            JobKey key = jobKey(group, name);
            requireExistingJob(key);
            action.run(scheduler);
            return Boolean.TRUE;
        });
    }

    private List<QuartzJobView> listJobsBlocking() throws SchedulerException {
        List<QuartzJobView> jobs = new ArrayList<>();
        for (String group : scheduler.getJobGroupNames()) {
            for (JobKey key : scheduler.getJobKeys(GroupMatcher.jobGroupEquals(group))) {
                JobDetail detail = scheduler.getJobDetail(key);
                if (detail != null) {
                    jobs.add(toView(detail));
                }
            }
        }
        return jobs.stream()
                .sorted(Comparator.comparing(QuartzJobView::group).thenComparing(QuartzJobView::name))
                .toList();
    }

    private QuartzJobView createJobBlocking(QuartzJobRequest request) throws SchedulerException {
        if (request == null) {
            throw badRequest("任务配置不能为空");
        }

        String name = requiredKeyPart(request.name(), "任务名称");
        String group = requiredKeyPart(request.group(), "任务分组");
        JobKey jobKey = JobKey.jobKey(name, group);
        TriggerKey triggerKey = TriggerKey.triggerKey(name + "-trigger", group);
        if (scheduler.checkExists(jobKey) || scheduler.checkExists(triggerKey)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "任务名称或触发器已存在");
        }

        Class<? extends Job> jobClass = resolveJobClass(request.className());
        JobDetail jobDetail = JobBuilder.newJob(jobClass)
                .withIdentity(jobKey)
                .withDescription(description(request.description()))
                .storeDurably()
                .build();
        Trigger trigger = buildTrigger(request, jobKey, triggerKey);

        try {
            scheduler.scheduleJob(jobDetail, trigger);
        } catch (ObjectAlreadyExistsException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "任务名称或触发器已存在", exception);
        }
        return toView(jobDetail);
    }

    private QuartzJobView updateJobBlocking(String group, String name, QuartzJobRequest request)
            throws SchedulerException {
        if (request == null) {
            throw badRequest("任务配置不能为空");
        }

        JobKey key = jobKey(group, name);
        requireExistingJob(key);
        if (!key.getName().equals(requiredKeyPart(request.name(), "任务名称"))
                || !key.getGroup().equals(requiredKeyPart(request.group(), "任务分组"))) {
            throw badRequest("编辑时不能修改任务名称或分组");
        }

        JobDetail existingDetail = scheduler.getJobDetail(key);
        List<? extends Trigger> existingTriggers = scheduler.getTriggersOfJob(key);
        if (existingDetail == null || existingTriggers.size() != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该任务的触发器状态不支持编辑");
        }

        Trigger existingTrigger = existingTriggers.get(0);
        Trigger.TriggerState existingState = scheduler.getTriggerState(existingTrigger.getKey());
        Class<? extends Job> jobClass = resolveJobClass(request.className());
        JobDetail updatedDetail = JobBuilder.newJob(jobClass)
                .withIdentity(key)
                .withDescription(description(request.description()))
                .usingJobData(existingDetail.getJobDataMap())
                .storeDurably()
                .build();
        Trigger updatedTrigger = buildTrigger(request, key, existingTrigger.getKey());

        boolean wasPaused = existingState == Trigger.TriggerState.PAUSED;
        if (!wasPaused) {
            scheduler.pauseJob(key);
        }
        try {
            scheduler.addJob(updatedDetail, true);
            if (scheduler.rescheduleJob(existingTrigger.getKey(), updatedTrigger) == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "定时任务触发器不存在");
            }
        } finally {
            if (!wasPaused) {
                scheduler.resumeJob(key);
            }
        }
        JobDetail savedDetail = scheduler.getJobDetail(key);
        return toView(savedDetail);
    }

    private QuartzJobView toView(JobDetail detail) throws SchedulerException {
        List<? extends Trigger> triggers = scheduler.getTriggersOfJob(detail.getKey());
        String schedule = triggers.stream()
                .map(this::describeSchedule)
                .collect(Collectors.joining(", "));
        String state = triggers.isEmpty()
                ? "NO_TRIGGER"
                : triggers.stream()
                        .map(trigger -> triggerState(trigger.getKey()))
                        .distinct()
                        .collect(Collectors.joining(", "));
        Date nextFireTime = triggers.stream()
                .map(Trigger::getNextFireTime)
                .filter(Objects::nonNull)
                .min(Date::compareTo)
                .orElse(null);
        Date previousFireTime = triggers.stream()
                .map(Trigger::getPreviousFireTime)
                .filter(Objects::nonNull)
                .max(Date::compareTo)
                .orElse(null);

        Trigger scheduleTrigger = triggers.stream().findFirst().orElse(null);
        QuartzJobRequest.ScheduleType scheduleType = null;
        String cronExpression = null;
        Integer intervalSeconds = null;
        if (scheduleTrigger instanceof org.quartz.CronTrigger cronTrigger) {
            scheduleType = QuartzJobRequest.ScheduleType.CRON;
            cronExpression = cronTrigger.getCronExpression();
        } else if (scheduleTrigger instanceof SimpleTrigger simpleTrigger) {
            scheduleType = QuartzJobRequest.ScheduleType.INTERVAL;
            intervalSeconds = Math.toIntExact(simpleTrigger.getRepeatInterval() / 1000);
        }

        return new QuartzJobView(
                detail.getKey().getName(),
                detail.getKey().getGroup(),
                detail.getJobClass().getName(),
                detail.getDescription(),
                schedule.isEmpty() ? "无触发器" : schedule,
                scheduleType,
                cronExpression,
                intervalSeconds,
                state,
                toInstant(nextFireTime),
                toInstant(previousFireTime));
    }

    private String triggerState(TriggerKey key) {
        try {
            return scheduler.getTriggerState(key).name();
        } catch (SchedulerException exception) {
            throw new IllegalStateException("无法读取 Quartz 触发器状态: " + key, exception);
        }
    }

    private String describeSchedule(Trigger trigger) {
        if (trigger instanceof org.quartz.CronTrigger cronTrigger) {
            return "Cron: " + cronTrigger.getCronExpression();
        }
        if (trigger instanceof SimpleTrigger simpleTrigger) {
            return "每 " + simpleTrigger.getRepeatInterval() / 1000 + " 秒";
        }
        return trigger.getClass().getSimpleName();
    }

    private Trigger buildTrigger(QuartzJobRequest request, JobKey jobKey, TriggerKey triggerKey) {
        TriggerBuilder<Trigger> builder = TriggerBuilder.newTrigger()
                .withIdentity(triggerKey)
                .forJob(jobKey)
                .startNow();

        if (request.scheduleType() == QuartzJobRequest.ScheduleType.CRON) {
            String cron = request.cronExpression() == null ? "" : request.cronExpression().trim();
            if (!CronExpression.isValidExpression(cron)) {
                throw badRequest("Cron 表达式无效");
            }
            return builder
                    .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                    .build();
        }

        if (request.scheduleType() == QuartzJobRequest.ScheduleType.INTERVAL) {
            Integer interval = request.intervalSeconds();
            if (interval == null || interval < 1) {
                throw badRequest("间隔秒数必须大于 0");
            }
            return builder
                    .withSchedule(SimpleScheduleBuilder.simpleSchedule()
                            .withIntervalInSeconds(interval)
                            .repeatForever())
                    .build();
        }

        throw badRequest("不支持的调度方式");
    }

    private Class<? extends Job> resolveJobClass(String className) {
        String normalizedName = className == null ? "" : className.trim();
        int separator = normalizedName.lastIndexOf('.');
        String packageName = separator < 0 ? "" : normalizedName.substring(0, separator);
        if (!(packageName.equals(ALLOWED_PACKAGE) || packageName.startsWith(ALLOWED_PACKAGE + "."))) {
            throw badRequest("Job 类必须位于 " + ALLOWED_PACKAGE + " 包下");
        }

        Class<?> candidate;
        try {
            candidate = Class.forName(normalizedName, false, getClass().getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw badRequest("找不到指定的 Job 类");
        }
        if (!Job.class.isAssignableFrom(candidate)
                || candidate.isInterface()
                || Modifier.isAbstract(candidate.getModifiers())) {
            throw badRequest("指定类必须是可实例化的 Quartz Job");
        }

        try {
            candidate.getConstructor();
        } catch (NoSuchMethodException exception) {
            throw badRequest("Job 类必须提供 public 无参构造函数");
        }
        return candidate.asSubclass(Job.class);
    }

    private void requireExistingJob(JobKey key) throws SchedulerException {
        if (!scheduler.checkExists(key)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "定时任务不存在");
        }
    }

    private JobKey jobKey(String group, String name) {
        return JobKey.jobKey(requiredKeyPart(name, "任务名称"), requiredKeyPart(group, "任务分组"));
    }

    private String requiredKeyPart(String value, String label) {
        String normalized = value == null ? "" : value.trim();
        if (!KEY_PART_PATTERN.matcher(normalized).matches()) {
            throw badRequest(label + "只能包含英文字母、数字、点、下划线和连字符，长度为 1 到 100");
        }
        return normalized;
    }

    private String description(String value) {
        if (value != null && value.length() > 250) {
            throw badRequest("描述不能超过 250 个字符");
        }
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Instant toInstant(Date value) {
        return value == null ? null : value.toInstant();
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private <T> T withQuartzScheduler(Callable<T> action) {
        try {
            return action.call();
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("Quartz operation failed", exception);
        }
    }

    @FunctionalInterface
    private interface SchedulerAction {
        void run(Scheduler scheduler) throws SchedulerException;
    }
}
