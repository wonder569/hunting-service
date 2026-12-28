package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.service.CandidateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** 过期只移出可用池，保留审计记录和共享的内容寻址产物。 */
@Component
public class CandidateExpireJob {
    private static final Logger log = LoggerFactory.getLogger(CandidateExpireJob.class);
    private final CandidateService candidates;

    public CandidateExpireJob(CandidateService candidates) {
        this.candidates = candidates;
    }

    @Scheduled(cron = "${app.hunting.expire-cron:0 15 3 * * *}", zone = "UTC")
    public void expire() {
        Instant cutoff = candidates.expiryCutoff(Instant.now());
        int count = candidates.expireBefore(cutoff);
        if (count > 0) {
            log.info("已标记过期候选人 count={}, cutoff={}", count, cutoff);
        }
    }
}
