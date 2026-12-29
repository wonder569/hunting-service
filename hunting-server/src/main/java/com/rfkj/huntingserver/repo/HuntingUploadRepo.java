package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.HuntingUpload;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface HuntingUploadRepo extends JpaRepository<HuntingUpload, Long> {

    List<HuntingUpload> findByTaskIdOrderByIdAsc(String taskId);

    List<HuntingUpload> findByTaskIdAndStatusOrderByIdAsc(String taskId, String status, Pageable page);

    Optional<HuntingUpload> findByIdAndTaskId(Long id, String taskId);

    long countByTaskIdAndStatus(String taskId, String status);

    long countByTaskIdAndStatusIn(String taskId, List<String> statuses);

    long countByStatusAndSentAtGreaterThanEqual(String status, Instant start);

    List<HuntingUpload> findByStatusAndUpdatedAtBeforeOrderByIdAsc(String status, Instant cutoff, Pageable page);

    @Modifying
    @Query("update HuntingUpload u set u.status = :status, u.attempts = u.attempts + :increment, "
            + "u.updatedAt = :now, u.sentAt = :sentAt, u.platformAssetId = :assetId, u.lastError = :error "
            + "where u.id = :id and u.status = :expected and u.attempts = :attempts")
    int transition(@Param("id") Long id, @Param("expected") String expected, @Param("attempts") int attempts,
                   @Param("status") String status,
                   @Param("increment") int increment, @Param("now") Instant now, @Param("sentAt") Instant sentAt,
                   @Param("assetId") String assetId, @Param("error") String error);

}
