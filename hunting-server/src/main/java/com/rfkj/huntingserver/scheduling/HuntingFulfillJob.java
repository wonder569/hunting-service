package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.service.HuntingFulfillService;
import com.rfkj.huntingserver.service.ScheduledTaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class HuntingFulfillJob {
    private static final Logger log = LoggerFactory.getLogger(HuntingFulfillJob.class);
    private final TaskRepo tasks;
    private final HuntingFulfillService fulfill;
    private final ScheduledTaskService scheduledTasks;
    private final HuntingProperties props;
    private final AgentPlatformGateway platform;

    public HuntingFulfillJob(TaskRepo tasks, HuntingFulfillService fulfill, ScheduledTaskService scheduledTasks,
                             HuntingProperties props, AgentPlatformGateway platform) {
        this.tasks = tasks;
        this.fulfill = fulfill;
        this.scheduledTasks = scheduledTasks;
        this.props = props;
        this.platform = platform;
    }

    @Scheduled(fixedDelayString = "${app.hunting.fulfill-interval-ms:60000}", initialDelayString = "${app.hunting.fulfill-initial-delay-ms:1000}")
    public void run() {
        if (!props.isEnabled()) {
            return;
        }
        var batch = PageRequest.of(0, props.getFulfillMaxTasksPerRound());
        for (String taskId : tasks.findStoppedHuntingTasksWithPendingWork(Instant.now(), batch)) {
            try {
                fulfill.discardStoppedWork(taskId);
            } catch (RuntimeException e) {
                log.warn("无法清理已停止寻人任务的待执行工作 taskId={} errorType={}", taskId, e.getClass().getSimpleName());
            }
        }
        fulfill.recoverUnconfirmedUploads();
        if (!platform.isEnabled()) {
            return;
        }
        boolean shortage = false;
        for (String taskId : tasks.findDueHuntingTasks(Instant.now(), batch)) {
            try {
                shortage |= fulfill.fulfill(taskId);
            } catch (RuntimeException e) {
                log.warn("寻人补齐未完成 taskId={} errorType={}", taskId, e.getClass().getSimpleName());
            }
        }
        if (shortage && props.getCollectTaskId() != null && !props.getCollectTaskId().isBlank()) {
            try {
                scheduledTasks.runNow(Integer.valueOf(props.getCollectTaskId().trim()));
            } catch (RuntimeException e) {
                log.warn("无法触发预配置的寻人采集任务 id={} errorType={}", props.getCollectTaskId(), e.getClass().getSimpleName());
            }
        }
    }
}
