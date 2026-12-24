package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.web.ApiException;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.control.CompilationFailedException;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 节点工具脚本入库前的编译校验。
 *
 * <p>脚本库是全局的：保存后会立刻推送到所有节点，节点编译失败时保留旧版本且不报错回服务端，
 * 结果是「脚本已保存但工具没更新」这种静默不一致。这里在入库前先编译一次，把语法错误挡在 API 层。</p>
 *
 * <p>只做编译与脚本类校验，不执行脚本顶层：顶层契约（name/description/inputSchema/handler）
 * 依赖节点注入的 {@code browserManage}，由节点 GroovyCore 在注册时校验。
 * 每次校验用独立的 GroovyClassLoader 并在结束时关闭，不留类加载器。</p>
 */
@Component
public class GroovyScriptValidator {

    /** 校验脚本正文，失败抛 400，错误消息带 Groovy 编译诊断的根因。 */
    public void validate(String content) {
        if (content == null || content.isBlank()) {
            throw ApiException.badRequest("Groovy 脚本正文不能为空");
        }
        try (GroovyClassLoader loader = new GroovyClassLoader(getClass().getClassLoader())) {
            Class<?> type = loader.parseClass(content, "GroovyTool.groovy");
            if (!Script.class.isAssignableFrom(type)) {
                throw ApiException.badRequest("工具脚本必须是可执行的 Groovy 脚本（顶层返回工具定义），不能只有类定义");
            }
        } catch (CompilationFailedException e) {
            throw ApiException.badRequest("Groovy 脚本编译失败：" + rootMessage(e));
        } catch (IOException e) {
            throw ApiException.badRequest("Groovy 脚本编译失败：" + rootMessage(e));
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String message = cur.getMessage();
        return message == null || message.isBlank() ? cur.getClass().getSimpleName() : message.trim();
    }
}