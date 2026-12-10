package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.GroovyScriptDto;
import com.rfkj.huntingserver.entity.GroovyScript;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Groovy 脚本列表数据源。
 */
@Service
@RequiredArgsConstructor
public class GroovyScriptTableService
        extends AbstractTableService<GroovyScript, Integer, GroovyScriptRepo, GroovyScriptDto> {

    private final GroovyScriptRepo groovyScriptRepo;

    @Override
    protected GroovyScriptRepo repository() {
        return groovyScriptRepo;
    }

    @Override
    protected List<String> searchFields() {
        // 脚本正文字段体积大且不参与模糊检索
        return List.of("title", "description", "md5", "version", "activated");
    }

    @Override
    protected Map<String, String> sortableFields() {
        return Map.of(
                "id", "id",
                "title", "title",
                "description", "description",
                "md5", "md5",
                "version", "version",
                "activated", "activated"
        );
    }

    @Override
    protected Map<String, String> filterFields() {
        return sortableFields();
    }

    @Override
    protected Function<GroovyScript, GroovyScriptDto> mapper() {
        return GroovyScriptDto::of;
    }
}
