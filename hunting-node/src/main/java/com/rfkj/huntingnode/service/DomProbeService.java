package com.rfkj.huntingnode.service;

import com.rfkj.huntingnode.runtime.BrowserCore;
import com.rfkj.huntingnode.runtime.BrowserManage;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * DOM 探针内置工具：供服务端（或调试台）通过 {@code tools/call dom-probe} 直接观察节点页面的
 * 精简 DOM 结构，无需依赖任何 Groovy 脚本。
 *
 * <p>与脚本内 {@code op.domSnapshot}/{@code op.query}/{@code op.inspectAt} 复用同一套
 * {@link com.rfkj.huntingnode.runtime.BrowserOperate} 实现，只是把「开会话 + 跑探针」包装成一个
 * 可被 MCP 直接调用的工具。探活绑定真实账号与渠道（会话/登录态），复用 {@link BrowserManage#with}
 * 的排队加锁与释放语义。</p>
 *
 * <p>探针只读（不点击、不输入），可安全重试。</p>
 */
@Service
public class DomProbeService {

    private final BrowserCore browserCore;

    public DomProbeService(BrowserCore browserCore) {
        this.browserCore = browserCore;
    }

    @Tool(name = "dom-probe", description = "DOM 探针：观察节点页面的精简 DOM 结构（snapshot 精简树 / query 按选择器查询 / inspect 命中测试），返回结构化 JSON，供确定选择器使用")
    public Object domProbe(String account, String channel, String action,
                           String selector, Double x, Double y) {
        if (account == null || account.isBlank()) {
            throw new IllegalArgumentException("account 不能为空");
        }
        if (channel == null || channel.isBlank()) {
            throw new IllegalArgumentException("channel 不能为空");
        }
        String act = action == null || action.isBlank() ? "snapshot" : action.trim().toLowerCase();
        BrowserManage bm = new BrowserManage(browserCore);
        return bm.with(account.trim(), channel.trim(), new groovy.lang.Closure<Object>(this) {
            @Override
            public Object call(Object opObj) {
                com.rfkj.huntingnode.runtime.BrowserOperate op = (com.rfkj.huntingnode.runtime.BrowserOperate) opObj;
                return switch (act) {
                    case "snapshot" -> op.domSnapshot(selector, 50, 60, 300);
                    case "query" -> {
                        if (selector == null || selector.isBlank()) {
                            throw new IllegalArgumentException("query 需要 selector");
                        }
                        yield op.query(selector.trim());
                    }
                    case "inspect" -> {
                        if (x == null || y == null) {
                            throw new IllegalArgumentException("inspect 需要 x、y 坐标");
                        }
                        yield op.inspectAt(x, y);
                    }
                    default -> throw new IllegalArgumentException("action 仅支持 snapshot / query / inspect");
                };
            }
        });
    }

    /** 便捷入口：返回结果带 action 标注，便于服务端解析。 */
    public Map<String, Object> probe(Map<String, Object> args) {
        String account = str(args.get("account"));
        String channel = str(args.get("channel"));
        String action = str(args.get("action"));
        String selector = str(args.get("selector"));
        Double x = num(args.get("x"));
        Double y = num(args.get("y"));
        Object result = domProbe(account, channel, action, selector, x, y);
        return Map.of("action", action == null || action.isBlank() ? "snapshot" : action,
                "ok", true, "data", result == null ? Map.of() : result);
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static Double num(Object value) {
        if (value instanceof Number n) return n.doubleValue();
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
