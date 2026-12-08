package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.QuartzJobRequest;
import com.rfkj.huntingserver.dto.QuartzJobView;
import com.rfkj.huntingserver.service.QuartzJobService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@RequestMapping("/quartz/jobs")
public class QuartzJobController {
    private final QuartzJobService quartzJobService;

    public QuartzJobController(QuartzJobService quartzJobService) {
        this.quartzJobService = quartzJobService;
    }

    @GetMapping
    public List<QuartzJobView> listJobs() {
        return quartzJobService.listJobs();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public QuartzJobView createJob(@RequestBody QuartzJobRequest request) {
        return quartzJobService.createJob(request);
    }

    @PutMapping("/{group}/{name}")
    public QuartzJobView updateJob(
            @PathVariable String group,
            @PathVariable String name,
            @RequestBody QuartzJobRequest request) {
        return quartzJobService.updateJob(group, name, request);
    }

    @PostMapping("/{group}/{name}/pause")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pauseJob(@PathVariable String group, @PathVariable String name) {
        quartzJobService.pauseJob(group, name);
    }

    @PostMapping("/{group}/{name}/resume")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resumeJob(@PathVariable String group, @PathVariable String name) {
        quartzJobService.resumeJob(group, name);
    }

    @PostMapping("/{group}/{name}/trigger")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void triggerJob(@PathVariable String group, @PathVariable String name) {
        quartzJobService.triggerJob(group, name);
    }

    @DeleteMapping("/{group}/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteJob(@PathVariable String group, @PathVariable String name) {
        quartzJobService.deleteJob(group, name);
    }
}
