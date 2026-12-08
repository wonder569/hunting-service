package com.rfkj.huntingserver.quartz;


import com.rfkj.huntingserver.dto.JobMetaData;
import com.rfkj.huntingserver.service.JobCoreService;
import org.springframework.beans.factory.annotation.Autowired;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

// 关键注解：禁止同一 JobDetail 并发执行
@DisallowConcurrentExecution
@Component
public class ChatJob implements Job {
    private static final Logger logger = LoggerFactory.getLogger(ChatJob.class);
    private static final int ENQUEUE_CONCURRENCY = 4;

    @Autowired
    private JobCoreService jobCoreService;



    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        Instant scheduledAt = context.getScheduledFireTime().toInstant();
        try {
            enqueueAccounts(context, scheduledAt);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new JobExecutionException("Could not enqueue ChatJob tasks", error);
        } catch (RuntimeException error) {
            logger.error("Could not enqueue ChatJob tasks", error);
            throw new JobExecutionException("Could not enqueue ChatJob tasks", error);
        }
    }

    private void enqueueAccounts(JobExecutionContext context, Instant scheduledAt)
            throws InterruptedException, JobExecutionException {
//        String triggerKey = context.getTrigger().getKey().toString();
//        List<JobMetaData> accounts = jobCoreService.getJobMetaData();
//        try (ExecutorService executor = Executors.newFixedThreadPool(ENQUEUE_CONCURRENCY)) {
//            List<Future<?>> tasks = new ArrayList<>();
//            for (JobMetaData account : accounts) {
//                tasks.add(executor.submit(
//                        () -> chatWorker.runWalk(account, idempotencyKey(triggerKey, scheduledAt, account))));
//            }
//            for (Future<?> task : tasks) {
//                try {
//                    task.get();
//                } catch (ExecutionException error) {
//                    throw new JobExecutionException("Could not enqueue ChatJob tasks", error.getCause());
//                }
//            }
//        }
    }

    private String idempotencyKey(String triggerKey, Instant scheduledAt, JobMetaData account) {
        String key = triggerKey + '|' + scheduledAt + '|' + account.getAccountNumber();
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
