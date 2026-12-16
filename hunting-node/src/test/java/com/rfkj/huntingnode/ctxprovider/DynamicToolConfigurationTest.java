package com.rfkj.huntingnode.ctxprovider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.jobs.NodeJobManager;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class DynamicToolConfigurationTest {
    @Test
    void startsWithoutApplicationProvidedObjectMapper() {
        new ApplicationContextRunner()
                .withBean(NodeJobManager.class, () -> new NodeJobManager(1))
                .withUserConfiguration(DynamicToolConfiguration.class)
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    assertNotNull(context.getBean(ObjectMapper.class));
                    assertNotNull(context.getBean(ToolRegistry.class));
                    assertNotNull(context.getBean(DynamicMcpToolPublisher.class));
                });
    }
}
