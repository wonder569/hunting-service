package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Candidate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface CandidateRepo extends JpaRepository<Candidate, Integer>, JpaSpecificationExecutor<Candidate> {
}
