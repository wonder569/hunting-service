package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.CandidateDto;
import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import com.rfkj.huntingserver.service.table.CandidateTableService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/dt/candidates")
@RequiredArgsConstructor
public class CandidateTableApiController {

    private final CandidateTableService candidateTableService;

    @GetMapping
    public DataTableResponse<CandidateDto> list(@RequestParam Map<String, String> params) {
        return candidateTableService.search(DataTableRequest.of(params));
    }
}
