package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.CandidateForm;
import com.rfkj.huntingserver.service.crud.CandidateCrudService;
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
@RequestMapping("/admin/api/candidates")
@RequiredArgsConstructor
public class CandidateCommandApiController {

    private final CandidateCrudService candidateCrudService;

    @GetMapping("/{id}")
    public CandidateForm detail(@PathVariable Integer id) {
        return candidateCrudService.detail(id);
    }

    @PostMapping
    public CandidateForm create(@RequestBody CandidateForm form) {
        return candidateCrudService.create(form);
    }

    @PutMapping("/{id}")
    public CandidateForm update(@PathVariable Integer id, @RequestBody CandidateForm form) {
        return candidateCrudService.update(id, form);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Boolean>> delete(@PathVariable Integer id) {
        candidateCrudService.delete(id);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
