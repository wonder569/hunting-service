package com.rfkj.huntingnode.runtime;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

@Slf4j
@Component
public class SeleniumOperate {

    private BrowserManage.SessionContext sessionContext;
    private final SeleniumCore seleniumCore;
    private final List<WebElement> records = new ArrayList<>();
    private final List<Map<String, String>> result = new ArrayList<>();

    public SeleniumOperate(SeleniumCore seleniumCore) {
        this.seleniumCore = seleniumCore;
    }


    public SeleniumOperate setSessionContext(BrowserManage.SessionContext sessionContext) {
        this.sessionContext = sessionContext;
        return this;
    }

    public SeleniumOperate start(String url) {
        this.sessionContext.lock.lock();
        try {
            if(this.sessionContext.driver == null || !SeleniumCore.isDriverAlive(this.sessionContext.driver)) {
                this.sessionContext.driver = new ChromeDriver(
                        seleniumCore.getService(),
                        this.sessionContext.getChromeOptions()
                );
                SeleniumCore.applyBiDiStealth(this.sessionContext.driver);
            }
            this.sessionContext.driver.get(url);
        } finally {
            this.sessionContext.lock.unlock();
        }
        return this;
    }

    public SeleniumOperate input(String selector,String inputValue) {

        try {
            if (selector == null || selector.isEmpty()) throw new IllegalArgumentException("Selector cannot be null or empty");
            WebElement element = new WebDriverWait(this.sessionContext.driver, Duration.ofSeconds(10))
                    .until(ExpectedConditions.presenceOfElementLocated(By.className(selector)));
            SeleniumCore.type(this.sessionContext.driver,element,inputValue,true);
        } catch (RuntimeException e) {
            this.sessionContext.lock.lock();
            log.error(e.getMessage());
        }
        return this;
    }


    public SeleniumOperate click(String selector) {
        try {
            if (selector == null || selector.isEmpty()) throw new IllegalArgumentException("Selector cannot be null or empty");
            WebElement element = new WebDriverWait(this.sessionContext.driver, Duration.ofSeconds(10))
                    .until(ExpectedConditions.presenceOfElementLocated(By.className(selector)));
            SeleniumCore.humanClick(this.sessionContext.driver,element);
        } catch (RuntimeException e) {
            this.sessionContext.lock.lock();
            log.error(e.getMessage());
        }
        return this;
    }

    public SeleniumOperate clickDownload(String selector) {
        // 点击完后，会触发下载动作，检测下载文件，返回上传后地址
        return this;
    }

    public SeleniumOperate list(String selector) {
        try {
            records.clear();
            if (selector == null || selector.isEmpty()) throw new IllegalArgumentException("Selector cannot be null or empty");
            WebElement element = new WebDriverWait(this.sessionContext.driver, Duration.ofSeconds(10))
                    .until(ExpectedConditions.presenceOfElementLocated(By.className(selector)));
            SeleniumCore.humanClick(this.sessionContext.driver,element);
            List<WebElement> list = this.sessionContext.driver.findElements(By.cssSelector(selector));
            records.addAll(list);
        } catch (RuntimeException e) {
            this.sessionContext.lock.lock();
            log.error(e.getMessage());
        }
        return this;
    }

    public SeleniumOperate iterator(String selector, Function<WebElement, Map<String,String>> fn) {
        result.clear();
        for (WebElement elem : records) {
            result.add(fn.apply(elem));
        }
        return this;
    }


    public Map<String,Object> end() {
        this.sessionContext.lock.unlock();
        return Map.of("code",200,"msg","success", "data", result);
    }


}
