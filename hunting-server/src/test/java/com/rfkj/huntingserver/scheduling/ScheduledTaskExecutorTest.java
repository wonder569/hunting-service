package com.rfkj.huntingserver.scheduling;

import org.junit.jupiter.api.Test;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduledTaskExecutorTest {
    private final ScheduledTaskRepo tasks = mock(ScheduledTaskRepo.class);
    private final ScheduledTaskLogRepo logs = mock(ScheduledTaskLogRepo.class);
    private final ScheduledTaskExecutor executor = new ScheduledTaskExecutor(tasks, logs, new GroovyEngine(), new SchedulerMcpProperties());
    private ScheduledGroovyTask task(String script) {
        var task = new ScheduledGroovyTask(); task.setId(1); task.setTitle("日志测试");
        task.setScriptContent(script); task.setEnabled(true); return task;
    }
    @Test void writesSuccessLog() {
        when(tasks.findById(1)).thenReturn(Optional.of(task("println '开始'; return 42")));
        executor.execute(1, false);
        var captor = org.mockito.ArgumentCaptor.forClass(ScheduledTaskLog.class);
        verify(logs, times(2)).saveAndFlush(captor.capture());
        var log = captor.getValue(); assertEquals("SUCCESS", log.getStatus());
        assertEquals("CRON", log.getTriggerType()); assertTrue(log.getOutput().contains("42"));
        assertNotNull(log.getFinishedAt());
    }
    @Test void writesFailureLogWithoutThrowing() {
        when(tasks.findById(1)).thenReturn(Optional.of(task("println 'before'; throw new IllegalStateException('boom')")));
        executor.execute(1, true);
        var captor = org.mockito.ArgumentCaptor.forClass(ScheduledTaskLog.class);
        verify(logs, times(2)).saveAndFlush(captor.capture());
        assertEquals("FAILED", captor.getValue().getStatus());
        assertTrue(captor.getValue().getErrorMessage().contains("boom"));
        assertTrue(captor.getValue().getOutput().contains("before"));
    }
    @Test void disabledTaskSkipsCronButAllowsManualExecution() {
        var task = task("return 'ok'"); task.setEnabled(false);
        when(tasks.findById(1)).thenReturn(Optional.of(task));
        executor.execute(1, false); verifyNoInteractions(logs);
        executor.execute(1, true); verify(logs, times(2)).saveAndFlush(any());
    }
    @Test void deletedTaskDoesNotExecute() {
        when(tasks.findById(1)).thenReturn(Optional.empty());
        executor.execute(1, true); verifyNoInteractions(logs);
    }
}
