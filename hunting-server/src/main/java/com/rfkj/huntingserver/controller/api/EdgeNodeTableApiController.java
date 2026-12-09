package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import com.rfkj.huntingserver.dto.EdgeNodeDto;
import com.rfkj.huntingserver.service.table.EdgeNodeTableService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/dt/edge-nodes")
@RequiredArgsConstructor
public class EdgeNodeTableApiController {

    private final EdgeNodeTableService edgeNodeTableService;

    @GetMapping
    public DataTableResponse<EdgeNodeDto> list(@RequestParam Map<String, String> params) {
        return edgeNodeTableService.search(DataTableRequest.of(params));
    }
}
