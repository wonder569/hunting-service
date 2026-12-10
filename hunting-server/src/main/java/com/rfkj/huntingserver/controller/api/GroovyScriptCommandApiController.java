package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.GroovyScriptContentForm;
import com.rfkj.huntingserver.dto.GroovyScriptForm;
import com.rfkj.huntingserver.service.crud.GroovyScriptCrudService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/groovy-scripts")
@RequiredArgsConstructor
public class GroovyScriptCommandApiController {

    private final GroovyScriptCrudService groovyScriptCrudService;

    @GetMapping("/{id}")
    public GroovyScriptForm detail(@PathVariable Integer id) {
        return groovyScriptCrudService.detail(id);
    }

    @PostMapping
    public GroovyScriptForm create(@RequestBody GroovyScriptForm form) {
        return groovyScriptCrudService.create(form);
    }

    @PutMapping("/{id}")
    public GroovyScriptForm update(@PathVariable Integer id, @RequestBody GroovyScriptForm form) {
        return groovyScriptCrudService.update(id, form);
    }

    @GetMapping("/{id}/content")
    public GroovyScriptContentForm content(@PathVariable Integer id) {
        return groovyScriptCrudService.content(id);
    }

    @PutMapping("/{id}/content")
    public GroovyScriptContentForm updateContent(@PathVariable Integer id,
                                                 @RequestBody GroovyScriptContentForm form) {
        return groovyScriptCrudService.updateContent(id, form);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Boolean>> delete(@PathVariable Integer id) {
        groovyScriptCrudService.delete(id);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
