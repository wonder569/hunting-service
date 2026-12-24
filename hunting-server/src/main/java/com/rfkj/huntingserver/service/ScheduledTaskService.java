package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.dto.ScheduledTaskForm;
import com.rfkj.huntingserver.entity.ScheduledTask;
import com.rfkj.huntingserver.entity.ScheduledTaskLog;
import com.rfkj.huntingserver.repo.ScheduledTaskLogRepo;
import com.rfkj.huntingserver.repo.ScheduledTaskRepo;
import com.rfkj.huntingserver.scheduling.GroovyEngine;
import com.rfkj.huntingserver.scheduling.QuartzTaskScheduler;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.quartz.CronExpression;
import org.quartz.SchedulerException;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.ParseException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

@Service
public class ScheduledTaskService {

    private final ScheduledTaskRepo tasks;
    private final ScheduledTaskLogRepo logs;
    private final QuartzTaskScheduler scheduler;
    private final GroovyEngine engine;

    public ScheduledTaskService(ScheduledTaskRepo tasks,
                                ScheduledTaskLogRepo logs,
                                QuartzTaskScheduler scheduler,
                                GroovyEngine engine) {
        this.tasks = tasks;
        this.logs = logs;
        this.scheduler = scheduler;
        this.engine = engine;
    }

    @Transactional(readOnly = true)
    public PageResult<ScheduledTask> page(Map<String, String> params) {
        String title = PageSupport.text(params, "title");
        Boolean enabled = parseEnabled(params);
        Specification<ScheduledTask> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("title"), title);
            if (enabled != null) {
                predicates.add(cb.equal(root.get("enabled"), enabled));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        return PageSupport.pageResult(tasks.findAll(spec, PageSupport.pageRequest(params)));
    }

    @Transactional(readOnly = true)
    public ScheduledTask detail(Integer id) {
        return tasks.findById(id)
                .orElseThrow(() -> ApiException.notFound("定时任务不存在，可能已被删除"));
    }

    public ScheduledTask save(Integer id, ScheduledTaskForm form) {
        if (form == null) {
            throw ApiException.badRequest("定时任务信息不能为空");
        }
        ScheduledTask existing = id == null ? null : detail(id);
        String title = clean(form.title());
        if (title.isEmpty()) {
            throw ApiException.badRequest("任务名称不能为空");
        }
        if (title.length() > 120) {
            throw ApiException.badRequest("任务名称不能超过 120 个字符");
        }
        String cronExpression = clean(form.cronExpression());
        if (!CronExpression.isValidExpression(cronExpression)) {
            throw ApiException.badRequest("无效的 Quartz Cron 表达式（6 或 7 段，包含秒）");
        }
        String timeZone = clean(form.timeZone());
        if (timeZone.isEmpty()) {
            timeZone = "Asia/Shanghai";
        }
        try {
            timeZone = ZoneId.of(timeZone).getId();
        } catch (Exception e) {
            throw ApiException.badRequest("无效的时区：" + timeZone);
        }
        String scriptContent = form.scriptContent();
        if (scriptContent == null || scriptContent.isBlank()) {
            throw ApiException.badRequest("Groovy 脚本不能为空");
        }
        String paramsJson = form.paramsJson() == null || form.paramsJson().isBlank()
                ? "{}" : form.paramsJson();
        try {
            engine.validate(scriptContent);
            engine.parseParams(paramsJson);
        } catch (Exception e) {
            throw ApiException.badRequest("脚本或参数校验失败：" + limit(e.getMessage(), 3000));
        }
        boolean enabled;
        if (form.enabled() != null) {
            enabled = form.enabled();
        } else {
            enabled = existing != null && existing.isEnabled();
        }
        if (enabled) {
            requireFutureFireTime(cronExpression, timeZone);
        }

        ScheduledTask task = existing == null ? new ScheduledTask() : existing;
        task.setTitle(title);
        task.setCronExpression(cronExpression);
        task.setTimeZone(timeZone);
        task.setEnabled(enabled);
        task.setScriptContent(scriptContent);
        task.setParamsJson(paramsJson);
        ScheduledTask saved = tasks.saveAndFlush(task);
        sync(saved);
        return saved;
    }

    public ScheduledTask toggle(Integer id) {
        ScheduledTask task = detail(id);
        boolean next = !task.isEnabled();
        if (next) {
            requireFutureFireTime(task.getCronExpression(), task.getTimeZone());
        }
        task.setEnabled(next);
        ScheduledTask saved = tasks.saveAndFlush(task);
        sync(saved);
        return saved;
    }

    public void delete(Integer id) {
        ScheduledTask task = detail(id);
        try {
            scheduler.remove(id);
        } catch (SchedulerException e) {
            throw new ApiException(503, "删除 Quartz 任务失败，请稍后重试");
        }
        tasks.delete(task);
    }

    public void runNow(Integer id) {
        ScheduledTask task = detail(id);
        try {
            scheduler.runNow(task);
        } catch (SchedulerException e) {
            throw new ApiException(503, "提交手动执行失败，请稍后重试");
        }
    }

    @Transactional(readOnly = true)
    public PageResult<ScheduledTaskLog> logs(Integer id, Map<String, String> params) {
        detail(id);
        return PageSupport.pageResult(logs.findByTaskId(id, PageSupport.pageRequest(params)));
    }

    private void sync(ScheduledTask task) {
        try {
            scheduler.sync(task);
        } catch (SchedulerException e) {
            throw new ApiException(503, "任务已保存，但 Quartz 同步失败，稍后会自动对账重试");
        }
    }

    private void requireFutureFireTime(String cronExpression, String timeZone) {
        try {
            CronExpression cron = new CronExpression(cronExpression);
            cron.setTimeZone(TimeZone.getTimeZone(ZoneId.of(timeZone)));
            if (cron.getNextValidTimeAfter(new Date()) == null) {
                throw ApiException.badRequest("该 Cron 表达式已没有未来执行时间");
            }
        } catch (ParseException e) {
            throw ApiException.badRequest("无效的 Quartz Cron 表达式");
        }
    }

    private Boolean parseEnabled(Map<String, String> params) {
        String value = PageSupport.text(params, "enabled");
        if (value == null) {
            return null;
        }
        if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) {
            return Boolean.valueOf(value);
        }
        throw ApiException.badRequest("enabled 必须为 true 或 false");
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max) + "\n[已截断]";
    }
}
