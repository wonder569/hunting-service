package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.GroovyScriptForm;
import com.rfkj.huntingserver.entity.GroovyScript;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import com.rfkj.huntingserver.web.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(classes = GroovyScriptGroupIntegrationTest.Application.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:groovy-groups;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.ai.mcp.client.enabled=false", "spring.ai.mcp.server.enabled=false"
})
class GroovyScriptGroupIntegrationTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
    @EntityScan(basePackageClasses = GroovyScript.class)
    @EnableJpaRepositories(basePackageClasses = GroovyScriptRepo.class)
    @Import({GroovyScriptService.class, GroovyScriptValidator.class})
    static class Application {
    }

    @Autowired GroovyScriptService scripts;

    @Test
    void defaultsReassignsAndFiltersGroupWithoutChangingScript() {
        String content = "return [name: 'fixture', description: 'fixture', inputSchema: [:], handler: { [:] }]";
        var first = scripts.create(new GroovyScriptForm(null, "默认脚本", null, null, null, content, null));
        assertEquals("其他", first.group());
        var second = scripts.create(new GroovyScriptForm(null, "渠道脚本", null, null, "N", content, "前程无忧"));
        assertEquals(second.id(), scripts.page(Map.of("group", "前程无忧", "activated", "N")).items().getFirst().id());
        assertEquals(0, scripts.page(Map.of("group", "前程无忧", "activated", "Y")).total());

        scripts.update(second.id(), new GroovyScriptForm(null, null, null, null, null, null, "系统工具"));
        scripts.update(second.id(), new GroovyScriptForm(null, null, "更新描述", null, null, null, null));
        assertEquals("系统工具", scripts.detail(second.id()).group());
        assertEquals(content, scripts.detail(second.id()).scriptContent());
        assertEquals(0, scripts.page(Map.of("group", "前程无忧")).total());
        assertEquals(2, scripts.page(Map.of()).total());
        assertThrows(ApiException.class, () -> scripts.update(second.id(),
                new GroovyScriptForm(null, null, null, null, null, null, "未知分组")));
        assertThrows(ApiException.class, () -> scripts.page(Map.of("group", "未知分组")));
    }
}
