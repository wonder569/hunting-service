package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.service.CandidateProfileService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 画像抽取调度：把 {@code profile_status = PENDING} 的候选人逐条交给 LLM 归一化。
 *
 * <p>与 {@link NodeHeartbeat} 同样的隔离方式——跑在独立的单线程执行器上，不占用 Spring 调度线程池：
 * 单条模型调用最长 {@code app.hunting.profile.timeout-seconds}（默认 60 秒），
 * 一批 20 条就是 20 分钟，放在共享池里会拖死任务队列调度与 Quartz 对账。
 * 上一轮没跑完时本轮直接跳过。</p>
 *
 * <p>刻意串行而不并发调用模型：抽取是后台补齐动作，不追求吞吐，
 * 串行能让失败原因与耗时在日志里一目了然，也避免把内网模型服务打满。</p>
 */
@Component
public class ProfileExtractJob {

    private static final Logger log = LoggerFactory.getLogger(ProfileExtractJob.class);

    private final CandidateProfileService profiles;
    private final HuntingProperties props;
    private final AtomicBoolean running = new AtomicBoolean();

    private ExecutorService worker;

    public ProfileExtractJob(CandidateProfileService profiles, HuntingProperties props) {
        this.profiles = profiles;
        this.props = props;
    }

    @PostConstruct
    void start() {
        this.worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "profile-extract");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    void stop() {
        if (worker != null) {
            worker.shutdownNow();
        }
    }

    @Scheduled(fixedDelayString = "${app.hunting.profile.interval-ms:60000}",
            initialDelayString = "${app.hunting.profile.interval-ms:60000}")
    public void tick() {
        if (!props.isEnabled() || !props.getProfile().isEnabled() || worker == null) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            log.debug("上一轮画像抽取尚未结束，本轮跳过");
            return;
        }
        try {
            worker.submit(() -> {
                try {
                    runBatch();
                } catch (RuntimeException e) {
                    log.warn("画像抽取轮次失败: {}", e.getMessage());
                } finally {
                    running.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            running.set(false);
        }
    }

    private void runBatch() {
        List<Integer> ids = profiles.findPendingIds(props.getProfile().getBatchSize());
        if (ids.isEmpty()) {
            return;
        }
        int done = 0;
        for (Integer id : ids) {
            if (Thread.currentThread().isInterrupted()) {
                log.info("画像抽取被中断，已处理 {}/{}", done, ids.size());
                return;
            }
            try {
                if (profiles.extract(id)) {
                    done++;
                }
            } catch (RuntimeException e) {
                // extract 内部已经把失败写回 profile_error，这里只兜住意外异常，保证批次继续。
                log.warn("画像抽取意外失败 candidate={}: {}", id, e.getMessage());
            }
        }
        log.info("画像抽取完成：{}/{} 成功", done, ids.size());
    }
}
