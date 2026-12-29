package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.GroovyScriptForm;
import com.rfkj.huntingserver.dto.GroovyScriptListItem;
import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.service.GroovyScriptService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 节点 MCP 工具脚本管理。保存/启停/删除后会异步推送到所有节点。 */
@RestController
@RequestMapping("/api/groovy-scripts")
public class GroovyScriptController {

    private final GroovyScriptService groovyScriptService;

    public GroovyScriptController(GroovyScriptService groovyScriptService) {
        this.groovyScriptService = groovyScriptService;
    }

    @GetMapping
    public PageResult<GroovyScriptListItem> page(@RequestParam Map<String, String> params) {
        return groovyScriptService.page(params);
    }

    @GetMapping("/{id}")
    public GroovyScriptForm detail(@PathVariable Integer id) {
        return groovyScriptService.detail(id);
    }

    @PostMapping
    public GroovyScriptForm create(@RequestBody GroovyScriptForm.Input form) {
        return groovyScriptService.create(form);
    }

    @PutMapping("/{id}")
    public GroovyScriptForm update(@PathVariable Integer id, @RequestBody GroovyScriptForm.Input form) {
        return groovyScriptService.update(id, form);
    }

    @PostMapping("/{id}/toggle")
    public GroovyScriptForm toggle(@PathVariable Integer id) {
        return groovyScriptService.toggle(id);
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> delete(@PathVariable Integer id) {
        groovyScriptService.delete(id);
        return Map.of("success", true);
    }
}
