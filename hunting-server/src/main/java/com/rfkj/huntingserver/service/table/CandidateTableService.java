package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.CandidateDto;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.repo.CandidateRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 候选人列表数据源。
 */
@Service
@RequiredArgsConstructor
public class CandidateTableService extends AbstractTableService<Candidate, Integer, CandidateRepo, CandidateDto> {

    private final CandidateRepo candidateRepo;

    @Override
    protected CandidateRepo repository() {
        return candidateRepo;
    }

    @Override
    protected List<String> searchFields() {
        return List.of("candidateName", "candidateJob", "candidateSource",
                "candidateChatStatus", "candidateContact");
    }

    @Override
    protected Map<String, String> sortableFields() {
        return Map.of(
                "id", "id",
                "candidateName", "candidateName",
                "candidateJob", "candidateJob",
                "candidateSource", "candidateSource",
                "candidateChatStatus", "candidateChatStatus",
                "candidateIsUploaded", "candidateIsUploaded",
                "candidateLastChatTime", "candidateLastChatTime"
        );
    }

    @Override
    protected Map<String, String> filterFields() {
        return Map.of(
                "candidateName", "candidateName",
                "candidateJob", "candidateJob",
                "candidateSource", "candidateSource",
                "candidateChatStatus", "candidateChatStatus",
                "candidateContact", "candidateContact",
                "candidateIsUploaded", "candidateIsUploaded"
        );
    }

    @Override
    protected Function<Candidate, CandidateDto> mapper() {
        return CandidateDto::of;
    }
}
