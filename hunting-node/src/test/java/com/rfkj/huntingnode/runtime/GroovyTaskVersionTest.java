package com.rfkj.huntingnode.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class GroovyTaskVersionTest {
    @Test
    void replacementCannotSilentlyChangeCapturedToolVersion() {
        GroovyCore core = new GroovyCore(null, null);
        try {
            core.compileAndRegister(source("old"));
            GroovyCore.CompiledTool old = core.requireTool("versioned");
            core.compileAndRegister(source("new"));
            assertThrows(IllegalStateException.class, () -> core.invoke(old, Map.of(), Map.of()));
            assertEquals("new", core.invoke("versioned", Map.of(), Map.of()));
        } finally {
            core.shutdown();
        }
    }

    @Test
    void replacementDoesNotInterruptAlreadyRunningCompiledTool() throws Exception {
        GroovyCore core = new GroovyCore(null, null);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            core.compileAndRegister("""
                    [name: 'versioned', inputSchema: [type: 'object'], handler: { args ->
                        context.entered.countDown()
                        context.release.await()
                        'old'
                    }]
                    """);
            GroovyCore.CompiledTool old = core.requireTool("versioned");
            var result = workers.submit(() -> core.invoke(old, Map.of(), Map.of("entered", entered, "release", release)));
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                core.compileAndRegister(source("new"));
                assertEquals("new", core.invoke("versioned", Map.of(), Map.of()));
            } finally {
                release.countDown();
            }
            assertEquals("old", result.get(3, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            core.shutdown();
        }
    }

    private String source(String version) {
        return "[name: 'versioned', inputSchema: [type: 'object'], handler: { args -> '" + version + "' }]";
    }
}
