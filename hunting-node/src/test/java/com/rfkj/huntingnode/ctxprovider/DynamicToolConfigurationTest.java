package com.rfkj.huntingnode.ctxprovider;

import com.rfkj.huntingnode.runtime.BrowserManage;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class DynamicToolConfigurationTest {
    @Test
    void startsWithoutApplicationProvidedObjectMapper() {
        new ApplicationContextRunner()
                .withBean(BrowserManage.class, () -> new BrowserManage(null, null))
                .withUserConfiguration(DynamicToolConfiguration.class)
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    assertNotNull(context.getBean(ToolRegistry.class));
                    assertNotNull(context.getBean(DynamicMcpToolPublisher.class));
                });
    }
}
