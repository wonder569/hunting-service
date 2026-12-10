package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.GroovyScript;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface GroovyScriptRepo extends JpaRepository<GroovyScript, Integer>, JpaSpecificationExecutor<GroovyScript> {

    Optional<GroovyScript> findByTitle(String title);
}
