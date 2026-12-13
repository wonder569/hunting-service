package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.service.DashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * 中后台页面路由。
 * 带 X-Partial 头时只返回内容片段（Thymeleaf fragment），用于 jQuery 局部刷新。
 */
@Controller
@RequestMapping("/admin")
@RequiredArgsConstructor
public class AdminController {

    private final DashboardService dashboardService;

    @GetMapping({"", "/", "/dashboard"})
    public String dashboard(Model model,
                            @RequestHeader(value = "X-Partial", required = false) String partial) {
        model.addAttribute("pageTitle", "仪表盘");
        model.addAttribute("activeMenu", "dashboard");
        model.addAttribute("stats", dashboardService.stats());
        return view("admin/dashboard", partial);
    }

    @GetMapping("/users")
    public String users(Model model,
                        @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "users", "用户管理", "admin/users", partial);
    }

    @GetMapping("/accounts")
    public String accounts(Model model,
                           @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "accounts", "账号管理", "admin/accounts", partial);
    }

    @GetMapping("/channels")
    public String channels(Model model,
                           @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "channels", "渠道管理", "admin/channels", partial);
    }

    @GetMapping("/edge-nodes")
    public String edgeNodes(Model model,
                            @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "edge-nodes", "边缘节点", "admin/edge-nodes", partial);
    }

    @GetMapping("/tasks")
    public String tasks(Model model,
                        @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "tasks", "任务管理", "admin/tasks", partial);
    }

    @GetMapping("/candidates")
    public String candidates(Model model,
                             @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "candidates", "候选人", "admin/candidates", partial);
    }

    @GetMapping("/groovy-scripts")
    public String groovyScripts(Model model,
                                @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "groovy-scripts", "Groovy 脚本", "admin/groovy-scripts", partial);
    }

    @GetMapping("/scheduled-tasks")
    public String scheduledTasks(Model model,
                                 @RequestHeader(value = "X-Partial", required = false) String partial) {
        return page(model, "scheduled-tasks", "定时任务", "admin/scheduled-tasks", partial);
    }

    private String page(Model model, String menu, String title, String template, String partial) {
        model.addAttribute("activeMenu", menu);
        model.addAttribute("pageTitle", title);
        return view(template, partial);
    }

    private String view(String name, String partial) {
        return "1".equals(partial) || "true".equalsIgnoreCase(partial)
                ? name + " :: content"
                : name;
    }
}
