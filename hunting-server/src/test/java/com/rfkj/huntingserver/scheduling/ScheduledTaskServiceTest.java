package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.web.ApiException;
import org.junit.jupiter.api.Test;
import org.quartz.SchedulerException;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduledTaskServiceTest {
    private final ScheduledTaskRepo tasks = mock(ScheduledTaskRepo.class);
    private final QuartzTaskScheduler quartz = mock(QuartzTaskScheduler.class);
    private final ScheduledTaskService service = new ScheduledTaskService(tasks, quartz, new GroovyEngine());
    private ScheduledTaskForm form(String cron, String zone, String source, String params) {
        return new ScheduledTaskForm("任务", cron, zone, false, source, params);
    }
    @Test void savesSourceAndKeepsDisabledByDefault() throws Exception {
        when(tasks.saveAndFlush(any())).thenAnswer(call -> { var task = (ScheduledGroovyTask) call.getArgument(0); task.setId(1); return task; });
        String source = "  println '中文'\nreturn params";
        var task = service.save(null, form("0 */5 * * * ?", "Asia/Shanghai", source, "{}"));
        assertEquals(source, task.getScriptContent()); assertFalse(task.isEnabled()); verify(quartz).sync(task);
    }
    @Test void rejectsBadCronZoneScriptAndJsonBeforePersisting() {
        assertThrows(ApiException.class, () -> service.save(null, form("invalid", "Asia/Shanghai", "return 1", "{}")));
        assertThrows(ApiException.class, () -> service.save(null, form("0 */5 * * * ?", "Bad/Zone", "return 1", "{}")));
        assertThrows(ApiException.class, () -> service.save(null, form("0 */5 * * * ?", "Asia/Shanghai", "def =", "{}")));
        assertThrows(ApiException.class, () -> service.save(null, form("0 */5 * * * ?", "Asia/Shanghai", "return 1", "[]")));
        verify(tasks, never()).saveAndFlush(any());
    }
    @Test void togglePersistsAndSynchronizes() throws Exception {
        var task = new ScheduledGroovyTask(); task.setId(1); task.setCronExpression("0 */5 * * * ?");
        when(tasks.findById(1)).thenReturn(Optional.of(task)); when(tasks.saveAndFlush(task)).thenReturn(task);
        assertTrue(service.toggle(1).isEnabled()); verify(quartz).sync(task);
    }
    @Test void reportsSavedButPendingOnQuartzFailure() throws Exception {
        var task = new ScheduledGroovyTask(); task.setId(1);
        when(tasks.saveAndFlush(any())).thenReturn(task); doThrow(new SchedulerException("offline")).when(quartz).sync(task);
        var error = assertThrows(ApiException.class, () -> service.save(null, form("0 */5 * * * ?", "Asia/Shanghai", "return 1", "{}")));
        assertEquals(503, error.getStatus()); assertTrue(error.getMessage().contains("已保存"));
    }
}
