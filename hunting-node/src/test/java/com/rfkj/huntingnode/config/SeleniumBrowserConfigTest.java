package com.rfkj.huntingnode.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SeleniumBrowserConfigTest {

    @Test
    void extractsBundledChromeDriverResource() throws Exception {
        Path directory = Files.createTempDirectory("hunting-driver-test");
        SeleniumBrowserConfig config = new SeleniumBrowserConfig(
                "",
                "classpath:lib/chromedriver.exe",
                directory.toString(),
                "",
                true,
                false);

        config.configure();

        Path extracted = Path.of(System.getProperty("webdriver.chrome.driver"));
        assertTrue(extracted.startsWith(directory));
        assertTrue(Files.isRegularFile(extracted));
        assertTrue(Files.size(extracted) > 0);
        assertTrue(!Boolean.parseBoolean(System.getProperty("hunting.browser.headless")));
    }
}
