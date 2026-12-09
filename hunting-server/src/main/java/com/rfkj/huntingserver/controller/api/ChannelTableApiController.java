package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.ChannelDto;
import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import com.rfkj.huntingserver.service.table.ChannelTableService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/dt/channels")
@RequiredArgsConstructor
public class ChannelTableApiController {

    private final ChannelTableService channelTableService;

    @GetMapping
    public DataTableResponse<ChannelDto> list(@RequestParam Map<String, String> params) {
        return channelTableService.search(DataTableRequest.of(params));
    }
}
