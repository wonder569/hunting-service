package com.rfkj.huntingnode.ctxprovider;

import java.util.List;

public record ScriptPolicy(
        long timeoutMs,                    // 执行超时(下传给节点调度)
        List<String> allowClasses,         // import 白名单
        boolean readOnly,                  // 只读标记
        int maxOutputBytes                 // 输出截断阈值
) {
    public static final ScriptPolicy DEFAULT = new ScriptPolicy(0, List.of(), true, 1024 * 1024);

    public ScriptPolicy {
        if (timeoutMs < 0 || maxOutputBytes < 0) {
            throw new IllegalArgumentException("超时和输出上限不能为负数");
        }
        allowClasses = allowClasses == null ? List.of() : List.copyOf(allowClasses);
    }
}
