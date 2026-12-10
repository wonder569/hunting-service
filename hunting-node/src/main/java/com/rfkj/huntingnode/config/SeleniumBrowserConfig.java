package com.rfkj.huntingnode.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Selenium runs against the system browser, but Selenium Java does not bundle ChromeDriver.
 * This component lets deployments point Selenium at an already installed local driver so
 * Selenium Manager does not need to download from the public internet.
 */
@Component
@Slf4j
public class SeleniumBrowserConfig {

    private final String driverPath;
    private final String driverResource;
    private final Path driverDirectory;
    private final String browserPath;
    private final boolean bidiEnabled;
    private final boolean headless;

    public SeleniumBrowserConfig(
            @Value("${browser.driver-path:}") String driverPath,
            @Value("${browser.driver-resource:classpath:lib/chromedriver.exe}") String driverResource,
            @Value("${browser.driver-directory:${browser.profile-root:${user.home}/.hunting}/drivers}") String driverDirectory,
            @Value("${browser.default-browser:}") String browserPath,
            @Value("${browser.bidi-enabled:true}") boolean bidiEnabled,
            @Value("${browser.headless:false}") boolean headless) {
        this.driverPath = driverPath;
        this.driverResource = driverResource;
        this.driverDirectory = Path.of(driverDirectory).toAbsolutePath().normalize();
        this.browserPath = browserPath;
        this.bidiEnabled = bidiEnabled;
        this.headless = headless;
    }

    @PostConstruct
    public void configure() {
        Path path = resolveConfiguredDriver();
        if (path != null) {
            System.setProperty("webdriver.chrome.driver", path.toString());
            log.info("使用本地 ChromeDriver: {}", path);
        } else {
            log.warn("未找到 ChromeDriver，将回退到 Selenium Manager；可配置 browser.driver-path 或 browser.driver-resource");
        }
        if (StringUtils.hasText(browserPath)) {
            System.setProperty("hunting.browser.binary", browserPath.trim());
        }
        System.setProperty("hunting.selenium.bidi", Boolean.toString(bidiEnabled));
        System.setProperty("hunting.browser.headless", Boolean.toString(headless));
    }

    private Path resolveConfiguredDriver() {
        if (StringUtils.hasText(driverPath)) {
            Path configured = Path.of(driverPath.trim()).toAbsolutePath().normalize();
            if (Files.isRegularFile(configured)) {
                return configured;
            }
            log.warn("配置的 ChromeDriver 不存在: {}，继续尝试读取 classpath 驱动", configured);
        }
        if (!StringUtils.hasText(driverResource)) {
            return null;
        }
        try {
            return extractDriverResource(driverResource.trim());
        } catch (Exception e) {
            log.warn("读取内置 ChromeDriver 失败: resource={}", driverResource, e);
            return null;
        }
    }

    private Path extractDriverResource(String configuredResource) throws IOException {
        String resource = configuredResource.startsWith("classpath:")
                ? configuredResource.substring("classpath:".length())
                : configuredResource;
        while (resource.startsWith("/")) {
            resource = resource.substring(1);
        }
        String fileName = Path.of(resource).getFileName().toString();
        Path target = driverDirectory.resolve(fileName).normalize();
        if (!driverDirectory.equals(target.getParent())) {
            throw new IOException("非法 ChromeDriver 资源路径: " + configuredResource);
        }
        Files.createDirectories(driverDirectory);

        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("classpath 资源不存在: " + resource);
            }
            Path temporary = Files.createTempFile(driverDirectory, "." + fileName + ".", ".tmp");
            try {
                Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
                try {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        }

        // Windows 不需要 POSIX 权限；在 Linux/macOS 运行时尽力设置可执行权限。
        target.toFile().setExecutable(true, false);
        return target;
    }
}
