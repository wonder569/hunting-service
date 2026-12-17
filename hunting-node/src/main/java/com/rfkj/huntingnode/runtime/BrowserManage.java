package com.rfkj.huntingnode.runtime;


import com.rfkj.huntingnode.utils.ProfilePathRules;
import lombok.Data;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;


/**
 * 浏览器管理，避免重复的关闭启动，短任务复用，任务独占
 */
@Component
public class BrowserManage {

    private final SeleniumCore seleniumCore;
    private final Map<String, WebDriver> browsersCtx = new HashMap<>();
    private final Map<String, List<Map<String,String>>> sessionCtx = new HashMap<>();
    private final List<Map> records = new ArrayList<>();
    private final List<Map> handleResult = new ArrayList<>();


    public BrowserManage(SeleniumCore seleniumCore) {
        this.seleniumCore = seleniumCore;
    }

    public BrowserManage start(String account,String channel) {
        ChromeOptions options = new SeleniumCore().getDefaultOptions(account, channel);
        String sessionKey = ProfilePathRules.profileKey(account, channel);
        WebDriver webDriver = new ChromeDriver(seleniumCore.getService(), options);
        browsersCtx.put(sessionKey, webDriver);
        sessionCtx.put(sessionKey,new ArrayList<>());
        return this;
    }



    public BrowserManage click(String sessionKey,String selector) {
        return this;
    }

    public BrowserManage input(String sessionKey,String selector,String value) {
        return this;
    }

    public BrowserManage iterator(String sessionKey,String selector) {
        // 将获取到的容器节点放到 sessionKey records
        // TODO：records.add();
        return this;
    }

    public BrowserManage each(Consumer<Map<String,String>> action) {
        for (Map map : records) {
            action.accept(map);
            handleResult.add(map);
        }
        return this;
    }

    public Map<String,String> end(String sessionKey){
        // TODO 待处理

        return null;
    }

    public Map<String,String> clearBySessionKey(String sessionKey) {
        browsersCtx.remove(sessionKey);
        sessionCtx.remove(sessionKey);
        return Map.of("code", "200","msg","success", "data",sessionKey);
    }

    /**
     * 达到的效果
     * Map map = 实例.start(xxxx)
     *              .click(xxxx)
     *              .input(xxxx)
     *              .click(xxxx)
     *              .iterator(xxx)
     *              .end()
     */

}
