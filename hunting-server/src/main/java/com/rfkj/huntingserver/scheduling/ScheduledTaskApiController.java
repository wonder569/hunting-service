package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import org.quartz.SchedulerException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/admin/api")
public class ScheduledTaskApiController {
    private final ScheduledTaskService service;
    private final ScheduledTaskTableService table;
    private final QuartzTaskScheduler scheduler;
    private final ScheduledTaskLogRepo logs;
    private final SchedulerMcpProperties mcp;
    public ScheduledTaskApiController(ScheduledTaskService service, ScheduledTaskTableService table,
            QuartzTaskScheduler scheduler, ScheduledTaskLogRepo logs, SchedulerMcpProperties mcp) {
        this.service = service; this.table = table; this.scheduler = scheduler; this.logs = logs; this.mcp = mcp;
    }
    @GetMapping("/dt/scheduled-tasks")
    public DataTableResponse<ScheduledTaskTableService.Row> list(@RequestParam Map<String, String> params) { return table.search(DataTableRequest.of(params)); }
    @GetMapping("/scheduled-tasks/{id}")
    public ScheduledGroovyTask detail(@PathVariable Integer id) { return service.detail(id); }
    @PostMapping("/scheduled-tasks")
    public ScheduledGroovyTask create(@RequestBody ScheduledTaskForm form) throws SchedulerException { return service.save(null, form); }
    @PutMapping("/scheduled-tasks/{id}")
    public ScheduledGroovyTask update(@PathVariable Integer id, @RequestBody ScheduledTaskForm form) throws SchedulerException { return service.save(id, form); }
    @DeleteMapping("/scheduled-tasks/{id}")
    public Map<String, Boolean> delete(@PathVariable Integer id) throws SchedulerException { service.delete(id); return Map.of("success", true); }
    @PostMapping("/scheduled-tasks/{id}/toggle")
    public ScheduledGroovyTask toggle(@PathVariable Integer id) { return service.toggle(id); }
    @PostMapping("/scheduled-tasks/{id}/run")
    public Map<String, Boolean> run(@PathVariable Integer id) throws SchedulerException { scheduler.runNow(service.detail(id)); return Map.of("queued", true); }
    @GetMapping("/scheduled-tasks/{id}/logs")
    public Map<String, Object> logs(@PathVariable Integer id, @RequestParam(defaultValue = "0") int page) {
        var result = logs.findByTaskId(id, PageRequest.of(Math.max(0, page), 20, Sort.by(Sort.Direction.DESC, "id")));
        return Map.of("data", result.getContent(), "totalPages", result.getTotalPages(), "page", result.getNumber());
    }
    @GetMapping("/scheduled-tasks/mcp-servers")
    public Set<String> servers() { return Set.copyOf(mcp.getServers().keySet()); }
}
