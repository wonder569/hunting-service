package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.CandidateListItem;
import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.service.CandidateService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/candidates")
public class CandidateController {
    private final CandidateService candidates;

    public CandidateController(CandidateService candidates) {
        this.candidates = candidates;
    }

    @GetMapping
    public PageResult<CandidateListItem> page(@RequestParam Map<String, String> params) {
        return candidates.page(params);
    }

    @GetMapping("/{id}")
    public Candidate detail(@PathVariable Integer id) {
        return candidates.findById(id);
    }

    @PostMapping("/{id}/release")
    public CandidateListItem release(@PathVariable Integer id) {
        return CandidateListItem.from(candidates.release(id));
    }
}
