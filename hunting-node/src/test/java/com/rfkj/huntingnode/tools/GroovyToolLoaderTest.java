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
    void everyScriptGetsABinding() {
        Binding binding = GroovyToolLoader.createGroovyBinding();

        assertNotNull(binding);
        assertEquals("org.openqa.selenium.chrome.ChromeDriver",
                ((Class<?>) binding.getVariable("ChromeDriver")).getName());
        assertEquals("org.openqa.selenium.By",
                ((Class<?>) binding.getVariable("By")).getName());
    }
}
