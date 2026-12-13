package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.service.table.AbstractTableService;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

@Service
public class ScheduledTaskTableService extends AbstractTableService<ScheduledGroovyTask, Integer, ScheduledTaskRepo, ScheduledTaskTableService.Row> {
    private final ScheduledTaskRepo tasks;
    public ScheduledTaskTableService(ScheduledTaskRepo tasks) { this.tasks = tasks; }
    protected ScheduledTaskRepo repository() { return tasks; }
    protected List<String> searchFields() { return List.of("title", "cronExpression", "timeZone"); }
    protected Map<String, String> sortableFields() { return Map.of("id", "id", "title", "title", "cronExpression", "cronExpression", "timeZone", "timeZone", "enabled", "enabled"); }
    protected Map<String, String> filterFields() { return sortableFields(); }
    protected Function<ScheduledGroovyTask, Row> mapper() { return t -> new Row(t.getId(), t.getTitle(), t.getCronExpression(), t.getTimeZone(), t.isEnabled()); }
    public record Row(Integer id, String title, String cronExpression, String timeZone, boolean enabled) { }
}
