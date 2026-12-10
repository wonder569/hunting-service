package com.rfkj.huntingserver.event;

/**
 * Groovy 脚本变更事件，事务提交后由 Webhook 通知第三方。
 *
 * @param action add / change / remove
 */
public record GroovyScriptChangedEvent(String action, Integer id, String title, String md5) {

    public static final String ADD = "add";
    public static final String CHANGE = "change";
    public static final String REMOVE = "remove";
}
