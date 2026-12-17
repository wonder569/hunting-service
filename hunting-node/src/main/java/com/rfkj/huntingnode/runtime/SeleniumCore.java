package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.utils.DriverExtractor;
import com.rfkj.huntingnode.utils.ProfilePathRules;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Data;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriverService;
import org.openqa.selenium.chrome.ChromeOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

@Data
@Component
public class SeleniumCore {



    @Value("${browser.default-browser:}")
    private String browserExePath;
    private ChromeDriverService service;



    @PostConstruct
    void init() {
        try {
            File driverFile = DriverExtractor.extract("lib/chromedriver.exe", "chromedriver.exe");

            service = new ChromeDriverService.Builder()
                    .usingDriverExecutable(driverFile)
                    .usingAnyFreePort()
                    .build();
            service.start();

        } catch (IOException e) {
            throw new UncheckedIOException("chromedriver 初始化失败", e); // 不要抛受检异常
        }
    }

    public ChromeDriverService getDriverService() {
        return service;
    }

    public ChromeOptions getDefaultOptions(String account,String channel) {
        String userProfile = ProfilePathRules.profileKey(account,channel);
        Path huntingDir = Paths.get(System.getProperty("user.home"), ".hunting");
        Path downloadDir = Paths.get(System.getProperty("user.home"), ".hunting-downloads");
        try {
            Files.createDirectories(huntingDir); // 不存在则创建，已存在不报错
            Files.createDirectories(downloadDir); // 不存在则创建，已存在不报错
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        System.out.println(huntingDir);
        ChromeOptions options = new ChromeOptions();
        options.setBinary(browserExePath);
        options.addArguments(
                "--headless=new",
                "--user-data-dir=" + huntingDir.toString(),
                "--profile-directory=" + userProfile,
                "--window-size=1280,800");
        options.setExperimentalOption("prefs", java.util.Map.of(
                "download.default_directory", downloadDir.toAbsolutePath().toString(),
                "download.prompt_for_download", false));
        return options;
    }


    public static boolean isSessionAlive(WebDriver driver) {
        if (driver == null) return false;
        try {
            driver.getWindowHandles(); // 会话失效会抛 NoSuchSessionException / UnreachableBrowserException
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }


    @PreDestroy
    void destroy() {
        if (service != null) {
            service.stop();
        }
    }


}
