package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.browser.BrowserAutomation;
import com.rfkj.huntingnode.browser.BrowserSessionManager;
import com.rfkj.huntingnode.utils.ProfilePathRules;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Groovy 工具脚本的浏览器流式入口（脚本内绑定名 {@code browserManage}）。
 *
 * <p>本类是 Spring 单例且不持有任何调用期状态：{@link #start} 每次都返回新的
 * {@link BrowserFlow}，由它携带本次脚本的行数据。浏览器实例统一由
 * {@link BrowserSessionManager} 创建、复用和关闭，脚本不得自行 new ChromeDriver。</p>
 *
 * <p>脚本示例：</p>
 * <pre>{@code
 * def result = browserManage.start(args)
 *     .open('https://rd6.zhaopin.com/resume')
 *     .click('.search-btn')
 *     .input('#keyword', args.keyword)
 *     .click('.submit')
 *     .iterator('.resume-list .item', [name: '.name', link: 'a.detail@href'])
 *     .each { row -> row.done = '1' }
 *     .end()
 * return result
 * }</pre>
 */
@Component
public class BrowserManage {

    private final BrowserAutomation browserAutomation;
    private final BrowserSessionManager sessionManager;

    public BrowserManage(BrowserAutomation browserAutomation, BrowserSessionManager sessionManager) {
        this.browserAutomation = browserAutomation;
        this.sessionManager = sessionManager;
    }

    /**
     * 推荐写法：直接传入平台注入的 args（服务端会附带 accountId / accountNumber / channelUrl）。
     */
    public BrowserFlow start(Map<String, ?> args) {
        if (args == null) {
            throw new IllegalArgumentException("args 不能为空");
        }
        return start(parseAccountId(args.get("accountId")),
                text(args.get("accountNumber")),
                text(args.get("channelUrl")));
    }

    public BrowserFlow start(Integer accountId, String accountNumber, String channelUrl) {
        String profileKey = ProfilePathRules.profileKey(accountNumber, channelUrl);
        // accountId 只用于会话切换判定；未传入时用 profileKey 的稳定值代替，保证同 Profile 复用。
        Integer sessionAccountId = accountId == null ? profileKey.hashCode() : accountId;
        return new BrowserFlow(browserAutomation, sessionManager, sessionAccountId, profileKey);
    }

    public BrowserFlow start(String accountNumber, String channelUrl) {
        return start(null, accountNumber, channelUrl);
    }

    private static Integer parseAccountId(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.valueOf(text.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("accountId 必须是数字：" + value);
            }
        }
        return null;
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }
}
