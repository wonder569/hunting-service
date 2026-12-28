package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.CandidateProfileTag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface CandidateProfileTagRepo extends JpaRepository<CandidateProfileTag, CandidateProfileTag.Key> {

    List<CandidateProfileTag> findByCandidateId(Integer candidateId);

    List<CandidateProfileTag> findByCandidateIdIn(List<Integer> candidateIds);

    /** 重抽画像前先清空旧标签，避免维度残留。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CandidateProfileTag t where t.candidateId = :candidateId")
    int deleteByCandidateId(@Param("candidateId") Integer candidateId);
}
