package com.rfkj.huntingserver.scheduling;

import org.junit.jupiter.api.*;
import org.quartz.*;
import org.quartz.impl.StdSchedulerFactory;
import org.springframework.context.support.StaticApplicationContext;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuartzTaskSchedulerTest {
    private Scheduler quartz;
    private ScheduledTaskRepo tasks;
    private QuartzTaskScheduler scheduler;
    @BeforeEach void setup() throws Exception {
        Properties properties = new Properties();
        properties.setProperty("org.quartz.scheduler.instanceName", "test-" + UUID.randomUUID());
        properties.setProperty("org.quartz.threadPool.threadCount", "2");
        properties.setProperty("org.quartz.jobStore.class", "org.quartz.simpl.RAMJobStore");
        quartz = new StdSchedulerFactory(properties).getScheduler();
        tasks = mock(ScheduledTaskRepo.class); scheduler = new QuartzTaskScheduler(quartz, tasks);
    }
    @AfterEach void close() throws Exception { quartz.shutdown(true); }
    private ScheduledGroovyTask task() {
        var task = new ScheduledGroovyTask(); task.setId(9); task.setTitle("quartz-test");
        task.setEnabled(true); task.setCronExpression("0 */5 * * * ?"); return task;
    }
    @Test void createsReschedulesAndDisablesCron() throws Exception {
        var task = task(); scheduler.sync(task);
        var trigger = (CronTrigger) quartz.getTrigger(QuartzTaskScheduler.triggerKey(9));
        assertEquals("Asia/Shanghai", trigger.getTimeZone().getID());
        assertEquals(CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING, trigger.getMisfireInstruction());
        task.setCronExpression("0 */10 * * * ?"); scheduler.sync(task);
        assertEquals(task.getCronExpression(), ((CronTrigger) quartz.getTrigger(QuartzTaskScheduler.triggerKey(9))).getCronExpression());
        task.setEnabled(false); scheduler.sync(task);
        assertNull(quartz.getTrigger(QuartzTaskScheduler.triggerKey(9)));
        assertTrue(quartz.checkExists(QuartzTaskScheduler.key(9)));
    }
    @Test void manualRunUsesSpringExecutorEvenWhenDisabled() throws Exception {
        var executor = mock(ScheduledTaskExecutor.class);
        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(call -> { latch.countDown(); return null; }).when(executor).execute(9, true);
        var context = new StaticApplicationContext(); context.getBeanFactory().registerSingleton("executor", executor);
        quartz.getContext().put("applicationContext", context);
        quartz.start(); var task = task(); task.setEnabled(false); scheduler.runNow(task);
        assertTrue(latch.await(5, TimeUnit.SECONDS)); verify(executor).execute(9, true); context.close();
    }
    @Test void reconcileRestoresTasksAndRemovesDeletedSchedules() throws Exception {
        scheduler.sync(task()); when(tasks.findAll()).thenReturn(List.of()); scheduler.reconcile();
        assertFalse(quartz.checkExists(QuartzTaskScheduler.key(9)));
        when(tasks.findAll()).thenReturn(List.of(task())); scheduler.reconcile();
        assertTrue(quartz.checkExists(QuartzTaskScheduler.key(9)));
    }
}
