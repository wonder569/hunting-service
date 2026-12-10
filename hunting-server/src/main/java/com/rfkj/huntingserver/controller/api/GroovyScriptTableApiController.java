package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import com.rfkj.huntingserver.dto.GroovyScriptDto;
import com.rfkj.huntingserver.service.table.GroovyScriptTableService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/dt/groovy-scripts")
@RequiredArgsConstructor
public class GroovyScriptTableApiController {

    private final GroovyScriptTableService groovyScriptTableService;

    @GetMapping
    public DataTableResponse<GroovyScriptDto> list(@RequestParam Map<String, String> params) {
        return groovyScriptTableService.search(DataTableRequest.of(params));
    }
}
