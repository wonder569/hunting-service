package com.rfkj.huntingnode.tools;

import groovy.lang.Binding;
import groovy.util.GroovyScriptEngine;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GroovyToolLoaderTest {

    @Test
    void seleniumFourTypesAreAvailableWithoutScriptImports() throws Exception {
        Path scripts = Files.createTempDirectory("groovy-selenium-test");
        Files.writeString(scripts.resolve("selenium-context.groovy"), """
                return [
                    driver: WebDriver.name,
                    locator: By.name,
                    options: ChromeOptions.name,
                    wait: WebDriverWait.name
                ]
                """);

        GroovyScriptEngine engine = GroovyToolLoader.createGroovyScriptEngine(scripts);
        Object result = engine.run("selenium-context.groovy", GroovyToolLoader.createGroovyBinding());

        assertNotNull(result);
        Map<?, ?> values = (Map<?, ?>) result;
        assertEquals("org.openqa.selenium.WebDriver", values.get("driver"));
        assertEquals("org.openqa.selenium.By", values.get("locator"));
        assertEquals("org.openqa.selenium.chrome.ChromeOptions", values.get("options"));
        assertEquals("org.openqa.selenium.support.ui.WebDriverWait", values.get("wait"));
    }

    @Test
    void scriptSourceIsDecodedAsUtf8() throws Exception {
        Path scripts = Files.createTempDirectory("groovy-utf8-test");
        Files.writeString(scripts.resolve("utf8.groovy"), """
                return [
                    name: 'utf8-test',
                    description: '使用 Selenium 4 搜索百度图片并返回图片地址',
                    handler: { args -> '中文内容正常' }
                ]
                """);

        GroovyScriptEngine engine = GroovyToolLoader.createGroovyScriptEngine(scripts);
        Map<?, ?> result = (Map<?, ?>) engine.run("utf8.groovy", GroovyToolLoader.createGroovyBinding());

        assertEquals("使用 Selenium 4 搜索百度图片并返回图片地址", result.get("description"));
        assertEquals("中文内容正常", ((groovy.lang.Closure<?>) result.get("handler")).call(Map.of()));
    }

    @Test
    void everyScriptGetsABinding() {
        Binding binding = GroovyToolLoader.createGroovyBinding();

        assertNotNull(binding);
        assertEquals("org.openqa.selenium.chrome.ChromeDriver",
                ((Class<?>) binding.getVariable("ChromeDriver")).getName());
        assertEquals("org.openqa.selenium.By",
                ((Class<?>) binding.getVariable("By")).getName());
    }
}
