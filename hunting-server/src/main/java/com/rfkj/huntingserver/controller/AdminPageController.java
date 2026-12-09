package com.rfkj.huntingserver.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * 中后台管理面板页面控制器（返回 Thymeleaf 视图）。
 * 页面本身公开访问，数据通过前端 Bearer Token 调用 /api/** 接口获取。
 */
@Controller
@RequestMapping("/admin")
public class AdminPageController {

    /**
     * 当前激活页的 key（请求路径中 /admin/ 之后的部分，如 dashboard / tasks / quartz-jobs）。
     * 在控制器层解析请求（此处 request 保证非空），供侧边栏模板高亮；
     * 避免在模板内直接访问 #httpServletRequest（当前渲染上下文中为 null，会导致渲染中断、页面被截断）。
     */
    @ModelAttribute("active")
    public String activePage(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        String path = (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) ? uri.substring(ctx.length()) : uri;
        return path.startsWith("/admin/") ? path.substring("/admin/".length()) : "";
    }

    @GetMapping
    public String index() {
        return "redirect:/admin/dashboard";
    }

    @GetMapping("/login")
    public String login() {
        return "admin/login";
    }

    @GetMapping("/dashboard")
    public String dashboard() {
        return "admin/dashboard";
    }

    @GetMapping("/tasks")
    public String tasks() {
        return "admin/tasks";
    }

    @GetMapping("/accounts")
    public String accounts() {
        return "admin/accounts";
    }

    @GetMapping("/channels")
    public String channels() {
        return "admin/channels";
    }

    @GetMapping("/edge-nodes")
    public String edgeNodes() {
        return "admin/edge-nodes";
    }

    @GetMapping("/playbooks")
    public String playbooks() {
        return "admin/playbooks";
    }

    @GetMapping("/users")
    public String users() {
        return "admin/users";
    }

    @GetMapping("/quartz-jobs")
    public String quartzJobs() {
        return "admin/quartz-jobs";
    }
}
