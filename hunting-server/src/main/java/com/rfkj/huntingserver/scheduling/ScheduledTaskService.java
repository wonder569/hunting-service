package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.web.ApiException;
import org.quartz.CronExpression;
import org.quartz.SchedulerException;
import org.springframework.stereotype.Service;
import java.time.ZoneId;
import java.util.Date;
import java.util.TimeZone;

@Service
public class ScheduledTaskService {
    private final ScheduledTaskRepo tasks;
    private final QuartzTaskScheduler scheduler;
    private final GroovyEngine engine;
    public ScheduledTaskService(ScheduledTaskRepo tasks, QuartzTaskScheduler scheduler, GroovyEngine engine) {
        this.tasks = tasks; this.scheduler = scheduler; this.engine = engine;
    }
    public ScheduledGroovyTask detail(Integer id) {
        return tasks.findById(id).orElseThrow(() -> ApiException.notFound("定时任务不存在"));
    }
    public ScheduledGroovyTask save(Integer id, ScheduledTaskForm form) throws SchedulerException {
        if (form.title() == null || form.title().isBlank() || form.title().length() > 120)
            throw ApiException.badRequest("任务名称必填，最长 120 字符");
        if (form.cronExpression() == null || !CronExpression.isValidExpression(form.cronExpression().trim()))
            throw ApiException.badRequest("无效的 Quartz Cron 表达式（6 或 7 段，包含秒）");
        String zone = form.timeZone() == null || form.timeZone().isBlank() ? "Asia/Shanghai" : form.timeZone().trim();
        try { ZoneId.of(zone); } catch (Exception e) { throw ApiException.badRequest("无效时区"); }
        try {
            engine.parseParams(form.paramsJson());
            engine.validate(form.scriptContent());
        } catch (Exception e) { throw ApiException.badRequest(ScheduledTaskExecutor.limit("脚本或参数校验失败: " + e.getMessage(), 3000)); }
        try {
            var cron = new CronExpression(form.cronExpression().trim()); cron.setTimeZone(TimeZone.getTimeZone(zone));
            if (Boolean.TRUE.equals(form.enabled()) && cron.getNextValidTimeAfter(new Date()) == null)
                throw ApiException.badRequest("该 Cron 已无未来执行时间");
        } catch (java.text.ParseException e) { throw ApiException.badRequest("Cron 表达式无效"); }
        var task = id == null ? new ScheduledGroovyTask() : detail(id);
        task.setTitle(form.title().trim()); task.setCronExpression(form.cronExpression().trim());
        task.setTimeZone(zone); task.setEnabled(Boolean.TRUE.equals(form.enabled()));
        task.setScriptContent(form.scriptContent());
        task.setParamsJson(form.paramsJson() == null || form.paramsJson().isBlank() ? "{}" : form.paramsJson());
        task = tasks.saveAndFlush(task);
        sync(task);
        return task;
    }
    public ScheduledGroovyTask toggle(Integer id) {
        var task = detail(id);
        if (!task.isEnabled()) {
            try {
                var cron = new CronExpression(task.getCronExpression());
                cron.setTimeZone(TimeZone.getTimeZone(task.getTimeZone()));
                if (cron.getNextValidTimeAfter(new Date()) == null) throw ApiException.badRequest("该 Cron 已无未来执行时间");
            } catch (java.text.ParseException e) { throw ApiException.badRequest("Cron 表达式无效"); }
        }
        task.setEnabled(!task.isEnabled());
        task = tasks.saveAndFlush(task); sync(task); return task;
    }
    public void delete(Integer id) throws SchedulerException {
        var task = detail(id);
        // Keep durable logs. A running invocation is allowed to finish.
        tasks.delete(task); scheduler.remove(id);
    }
    private void sync(ScheduledGroovyTask task) {
        try { scheduler.sync(task); }
        catch (SchedulerException e) { throw new ApiException(503, "任务已保存，Quartz 同步失败，将自动重试"); }
    }
}
