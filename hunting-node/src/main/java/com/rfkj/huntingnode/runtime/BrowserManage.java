package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.utils.ProfilePathRules;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;



@Component
public class BrowserManage {

    private final SeleniumCore seleniumCore;
    private final ConcurrentHashMap<String, SessionContext> sessionsMap = new ConcurrentHashMap<>();
    public static class SessionContext {
        private String sessionKey;
        private ChromeOptions chromeOptions;
        final ReentrantLock lock = new ReentrantLock();
        // sessionData 可以用来存储数据
        final List<Map<String, String>> sessionData = new ArrayList<>();
        volatile WebDriver driver;
        volatile long lastAccessNanos = System.nanoTime();

        public SessionContext(String sessionKey,ChromeOptions chromeOptions) {
            this.sessionKey = sessionKey;
            this.chromeOptions = chromeOptions;
        }


        public void add(Map<String, String> sessionData) {
            this.sessionData.add(sessionData);
        }

        public void clearSessionData() {
            sessionData.clear();
        }

        public String getSessionKey() {
            return sessionKey;
        }

        public ChromeOptions getChromeOptions() {
            return chromeOptions;
        }
    }

    public BrowserManage(SeleniumCore seleniumCore) {
        this.seleniumCore = seleniumCore;
    }



    public SeleniumOperate run(String accountNumber, String channelUrl) {
        ChromeOptions options = seleniumCore.getDefaultOptions(accountNumber, channelUrl);
        String sessionKey = ProfilePathRules.profileKey(accountNumber, channelUrl);
        SessionContext sessionContext = sessionsMap.computeIfAbsent(sessionKey, k -> new SessionContext(sessionKey,options));
        return new SeleniumOperate(seleniumCore).setSessionContext(sessionContext);
    }


    /**
     * WebDriver driver = new ChromeDriver(options);
     * SeleniumCore.applyBiDiStealth(driver);
     */
}
