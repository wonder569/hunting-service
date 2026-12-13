package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.service.DashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仪表盘统计接口：供前端 SPA 局部导航进入仪表盘时刷新统计数据。
 */
@RestController
@RequestMapping("/admin/api")
@RequiredArgsConstructor
public class DashboardApiController {

    private final DashboardService dashboardService;

    @GetMapping("/dashboard/stats")
    public DashboardService.DashboardStats stats() {
        return dashboardService.stats();
    }
}
