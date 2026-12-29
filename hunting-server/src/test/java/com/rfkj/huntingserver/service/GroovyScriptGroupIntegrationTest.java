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
        String content = "return [name: 'fixture', description: '测试描述', inputSchema: [:], handler: { [:] }]";
        var first = scripts.create(new GroovyScriptForm.Input(null, null, content, null));
        assertEquals("其他", first.group());
        assertEquals("fixture", first.title());
        assertEquals("测试描述", first.description());
        String channelContent = content.replace("name: 'fixture'", "name: 'channel_fixture', title: '渠道脚本'");
        var second = scripts.create(new GroovyScriptForm.Input("1.2", "N", channelContent, "前程无忧"));
        assertEquals("渠道脚本", second.title());
        assertEquals("1.2", second.version());
        assertEquals(second.id(), scripts.page(Map.of("group", "前程无忧", "activated", "N")).items().getFirst().id());
        assertEquals(0, scripts.page(Map.of("group", "前程无忧", "activated", "Y")).total());

        var regrouped = scripts.update(second.id(), new GroovyScriptForm.Input(null, null, null, "系统工具"));
        assertEquals("系统工具", regrouped.group());
        assertEquals("渠道脚本", regrouped.title());
        assertEquals(channelContent, regrouped.scriptContent());

        String edited = channelContent.replace("渠道脚本", "更新标题").replace("测试描述", "更新描述");
        scripts.update(second.id(), new GroovyScriptForm.Input(null, null, edited, null));
        var reloaded = scripts.detail(second.id());
        assertEquals("更新标题", reloaded.title());
        assertEquals("更新描述", reloaded.description());
        assertEquals(edited, reloaded.scriptContent());
        assertEquals(second.id(), scripts.page(Map.of("title", "更新标题")).items().getFirst().id());
        assertEquals(0, scripts.page(Map.of("group", "前程无忧")).total());
        assertEquals(2, scripts.page(Map.of()).total());
        assertThrows(ApiException.class, () -> scripts.update(second.id(),
                new GroovyScriptForm.Input(null, null, content, null)));
        assertThrows(ApiException.class, () -> scripts.update(second.id(),
                new GroovyScriptForm.Input(null, null, null, "未知分组")));
        assertThrows(ApiException.class, () -> scripts.page(Map.of("group", "未知分组")));
    }
}
