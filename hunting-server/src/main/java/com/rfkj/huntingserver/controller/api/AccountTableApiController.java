package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.AccountDto;
import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import com.rfkj.huntingserver.service.table.AccountTableService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/dt/accounts")
@RequiredArgsConstructor
public class AccountTableApiController {

    private final AccountTableService accountTableService;

    @GetMapping
    public DataTableResponse<AccountDto> list(@RequestParam Map<String, String> params) {
        return accountTableService.search(DataTableRequest.of(params));
    }
}
