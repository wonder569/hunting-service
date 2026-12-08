package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.PlayBook;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface PlayBookRepo extends JpaRepository<PlayBook, Integer>, JpaSpecificationExecutor<PlayBook> {
}
