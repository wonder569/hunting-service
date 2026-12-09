package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.dto.CandidateForm;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@Transactional
public class CandidateCrudService {

    private final CandidateRepo candidateRepo;

    @Transactional(readOnly = true)
    public CandidateForm detail(Integer id) {
        return CandidateForm.of(findById(id));
    }

    public CandidateForm create(CandidateForm form) {
        Candidate candidate = new Candidate();
        apply(candidate, form);
        return CandidateForm.of(candidateRepo.save(candidate));
    }

    public CandidateForm update(Integer id, CandidateForm form) {
        Candidate candidate = findById(id);
        apply(candidate, form);
        return CandidateForm.of(candidateRepo.save(candidate));
    }

    public void delete(Integer id) {
        candidateRepo.delete(findById(id));
    }

    private Candidate findById(Integer id) {
        return candidateRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("候选人不存在，可能已被删除"));
    }

    private void apply(Candidate candidate, CandidateForm form) {
        String name = CrudValidation.requireText(form.candidateName(), "候选人姓名");
        String source = CrudValidation.normalize(form.candidateSource());
        String job = CrudValidation.normalize(form.candidateJob());
        candidate.setCandidateName(name);
        candidate.setCandidateSource(source);
        candidate.setCandidateJob(job);
        candidate.setUniqueKey(name + "|" + (job == null ? "" : job) + "|" + (source == null ? "" : source));
        candidate.setCandidateDescription(CrudValidation.normalize(form.candidateDescription()));
        candidate.setCandidateResume(StringUtils.hasText(form.candidateResume()) ? form.candidateResume() : null);
        candidate.setCandidateOnlineLink(CrudValidation.normalize(form.candidateOnlineLink()));
        candidate.setCandidateContact(CrudValidation.normalize(form.candidateContact()));
        candidate.setCandidateChatStatus(CrudValidation.normalize(form.candidateChatStatus()));
        candidate.setCandidateLastChatTime(CrudValidation.normalize(form.candidateLastChatTime()));
        candidate.setCandidateIsUploaded(Boolean.TRUE.equals(form.candidateIsUploaded()));
    }
}
