package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.GroovyScript;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface GroovyScriptRepo extends JpaRepository<GroovyScript, Integer>, JpaSpecificationExecutor<GroovyScript> {

    boolean existsByTitle(String title);
}
