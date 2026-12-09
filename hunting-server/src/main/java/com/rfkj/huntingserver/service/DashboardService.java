package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.repo.UserRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 仪表盘统计：只做各表计数聚合，与列表查询分离。
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardService {

    private final UserRepo userRepo;
    private final AccountRepo accountRepo;
    private final ChannelRepo channelRepo;
    private final EdgeNodeRepo edgeNodeRepo;
    private final TaskRepo taskRepo;
    private final CandidateRepo candidateRepo;

    public DashboardStats stats() {
        return new DashboardStats(
                taskRepo.count(),
                candidateRepo.count(),
                accountRepo.count(),
                channelRepo.count(),
                edgeNodeRepo.count(),
                userRepo.count()
        );
    }

    public record DashboardStats(long tasks,
                                 long candidates,
                                 long accounts,
                                 long channels,
                                 long edgeNodes,
                                 long users) {
    }
}
