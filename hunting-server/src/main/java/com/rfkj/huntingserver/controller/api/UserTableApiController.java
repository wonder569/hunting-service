package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import com.rfkj.huntingserver.dto.UserDto;
import com.rfkj.huntingserver.service.table.UserTableService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/dt/users")
@RequiredArgsConstructor
public class UserTableApiController {

    private final UserTableService userTableService;

    @GetMapping
    public DataTableResponse<UserDto> list(@RequestParam Map<String, String> params) {
        return userTableService.search(DataTableRequest.of(params));
    }
}
