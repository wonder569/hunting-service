package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.AiGenerateScriptForm;
import com.rfkj.huntingserver.dto.AiGenerateScriptResult;
import com.rfkj.huntingserver.dto.AiRepairScriptForm;
import com.rfkj.huntingserver.service.AiScriptGenerateService;
import com.rfkj.huntingserver.service.DomProbeService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** AI 生成/修改工具脚本。生成后走 GroovyScriptService 落库并推送到节点。 */
@RestController
@RequestMapping("/api/ai")
public class AiScriptController {

    private final AiScriptGenerateService generateService;
    private final DomProbeService domProbeService;

    public AiScriptController(AiScriptGenerateService generateService, DomProbeService domProbeService) {
        this.generateService = generateService;
        this.domProbeService = domProbeService;
    }

    @PostMapping("/generate-script")
    public AiGenerateScriptResult generate(@RequestBody AiGenerateScriptForm form) {
        return generateService.generate(form);
    }

    @PostMapping("/repair-script")
    public Map<String, String> repair(@RequestBody AiRepairScriptForm form) {
        return Map.of("scriptContent", generateService.repair(form));
    }

    /** 探活：驱动节点执行 dom-probe，返回精简 DOM 快照。 */
    @PostMapping("/probe")
    public Map<String, Object> probe(@RequestBody Map<String, Object> body) {
        Integer nodeId = asInt(body.get("nodeId"));
        Integer accountId = asInt(body.get("accountId"));
        String accountNumber = str(body.get("accountNumber"));
        String action = str(body.get("action"));
        String selector = str(body.get("selector"));
        Double x = asDouble(body.get("x"));
        Double y = asDouble(body.get("y"));
        return domProbeService.probe(nodeId, accountId, accountNumber, action, selector, x, y);
    }

    /** 自动探活 + 生成：探活结果自动作为 DOM 快照喂给 AI。 */
    @PostMapping("/probe-and-generate")
    public AiGenerateScriptResult probeAndGenerate(@RequestBody Map<String, Object> body) {
        AiGenerateScriptForm form = new AiGenerateScriptForm(
                str(body.get("title")), str(body.get("description")), str(body.get("requirement")),
                str(body.get("domSnapshot")), str(body.get("referenceScript")), str(body.get("scriptContent")));
        Integer nodeId = asInt(body.get("nodeId"));
        Integer accountId = asInt(body.get("accountId"));
        String accountNumber = str(body.get("accountNumber"));
        String action = str(body.get("action"));
        String selector = str(body.get("selector"));
        Double x = asDouble(body.get("x"));
        Double y = asDouble(body.get("y"));
        return generateService.probeAndGenerate(form, nodeId, accountId, accountNumber, action, selector, x, y);
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static Integer asInt(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Double asDouble(Object value) {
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
