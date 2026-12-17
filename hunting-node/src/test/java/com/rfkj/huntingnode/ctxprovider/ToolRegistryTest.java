package com.rfkj.huntingnode.ctxprovider;

import com.rfkj.huntingnode.browser.BrowserAutomation;
import com.rfkj.huntingnode.browser.BrowserPage;
import com.rfkj.huntingnode.browser.BrowserSession;
import com.rfkj.huntingnode.browser.PageElement;
import com.rfkj.huntingnode.runtime.BrowserManage;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ToolRegistryTest {
    private final ScriptCompiler compiler = new ScriptCompiler(getClass().getClassLoader());
    private final ToolRegistry registry = new ToolRegistry(compiler, null);

    @AfterEach
    void close() { compiler.close(); }

    private DynamicToolDefinition def(String name, String source) {
        return new DynamicToolDefinition(name, "description", Map.of("type", "object"), source,
                ScriptPolicy.DEFAULT, "v1");
    }

    private McpSchema.CallToolResult call(String name) {
        return registry.dispatch(new McpSchema.CallToolRequest(name, Map.of("value", "ok")));
    }

    @Test
    void registrationAndListingNeverCompile() {
        registry.register(def("one", "return args.value"));
        assertEquals(1, registry.listTools().size());
        assertEquals(0, compiler.compilationCount());
        assertEquals(0, registry.compiledCacheSize());
        assertFalse(call("one").isError());
        assertFalse(call("one").isError());
        assertEquals(1, compiler.compilationCount());
    }

    @Test
    void concurrentCallsCompileOnlyOnce() throws Exception {
        registry.register(def("same", "return args.value"));
        var pool = Executors.newFixedThreadPool(16);
        try {
            List<Callable<McpSchema.CallToolResult>> tasks = new ArrayList<>();
            for (int i = 0; i < 100; i++) tasks.add(() -> call("same"));
            for (var future : pool.invokeAll(tasks)) assertFalse(future.get().isError());
            assertEquals(1, compiler.compilationCount());
            assertEquals(1, registry.compileSuccessCount());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void failureCachedAndFixedOnUpdate() {
        registry.register(def("broken", "return ("));
        assertTrue(call("broken").isError());
        assertTrue(call("broken").isError());
        assertEquals(1, compiler.compilationCount());
        registry.register(def("broken", "return args.value"));
        assertFalse(call("broken").isError());
        assertEquals(2, compiler.compilationCount());
    }

    @Test
    void identicalSourceAcrossToolsAndMetadataUpdateReuseClass() {
        registry.register(def("a", "return args.value"));
        registry.register(def("b", "return args.value"));
        assertFalse(call("a").isError());
        assertFalse(call("b").isError());
        registry.register(new DynamicToolDefinition("a", "updated", Map.of("type", "object"),
                "return args.value", ScriptPolicy.DEFAULT, "v2"));
        assertFalse(call("a").isError());
        assertEquals(1, compiler.compilationCount());
        assertEquals("updated", registry.listTools().stream().filter(t -> t.name().equals("a"))
                .findFirst().orElseThrow().description());
    }

    @Test
    void injectsBrowserManageIntoGroovyBinding() {
        BrowserAutomation automation = mock(BrowserAutomation.class);
        BrowserSession session = mock(BrowserSession.class);
        BrowserPage page = mock(BrowserPage.class);
        when(session.page()).thenReturn(page);
        when(automation.withSession(anyInt(), anyString(), any())).thenAnswer(invocation -> {
            Function<BrowserSession, Object> action = invocation.getArgument(2);
            return action.apply(session);
        });
        BrowserManage browserManage = new BrowserManage(automation, null);
        ToolRegistry registryWithBrowser = new ToolRegistry(compiler, Map.of("browserManage", browserManage));
        registryWithBrowser.register(def("browser-binding",
                "browserManage.start(1, '13569829700', 'https://rd6.zhaopin.com').click('#submit')"));

        McpSchema.CallToolResult result = registryWithBrowser.dispatch(
                new McpSchema.CallToolRequest("browser-binding", Map.of()));
        assertFalse(result.isError(), () -> String.valueOf(result.content()));
        verify(page).click("#submit");
    }

    @Test
    void browserFlowIteratorAndEachWorkInsideGroovyScript() {
        BrowserAutomation automation = mock(BrowserAutomation.class);
        BrowserSession session = mock(BrowserSession.class);
        BrowserPage page = mock(BrowserPage.class);
        PageElement item = mock(PageElement.class);
        PageElement name = mock(PageElement.class);
        when(session.page()).thenReturn(page);
        when(page.elements(".item")).thenReturn(List.of(item));
        when(item.findAll(".name")).thenReturn(List.of(name));
        when(name.text()).thenReturn(" 张三 ");
        when(item.text()).thenReturn(" 整行文本 ");
        when(automation.withSession(anyInt(), anyString(), any())).thenAnswer(invocation -> {
            Function<BrowserSession, Object> action = invocation.getArgument(2);
            return action.apply(session);
        });
        ToolRegistry registryWithBrowser = new ToolRegistry(compiler,
                Map.of("browserManage", new BrowserManage(automation, null)));
        registryWithBrowser.register(def("browser-flow",
                "def r = browserManage.start(1, '13569829700', 'https://rd6.zhaopin.com')"
                        + ".iterator('.item', [name: '.name', raw: '.'])"
                        + ".each { row -> row.tag = 'ok' }"
                        + ".end()\nreturn r"));

        McpSchema.CallToolResult result = registryWithBrowser.dispatch(
                new McpSchema.CallToolRequest("browser-flow", Map.of()));
        assertFalse(result.isError(), () -> String.valueOf(result.content()));
        String text = result.content().toString();
        assertTrue(text.contains("name=张三"), text);
        assertTrue(text.contains("raw=整行文本"), text);
        assertTrue(text.contains("tag=ok"), text);
    }

    @Test
    void zhaopinOpenScriptHandlesQrLoginRedirect() {
        BrowserAutomation automation = mock(BrowserAutomation.class);
        BrowserSession session = mock(BrowserSession.class);
        BrowserPage page = mock(BrowserPage.class);
        when(session.page()).thenReturn(page);
        when(page.currentUrl()).thenReturn("https://passport.zhaopin.com/login", "https://rd6.zhaopin.com/");
        when(page.title()).thenReturn("智联招聘");
        when(automation.withSession(any(), any(), any())).thenAnswer(invocation -> {
            Function<BrowserSession, Object> action = invocation.getArgument(2);
            return action.apply(session);
        });
        ToolRegistry registryWithBrowser = new ToolRegistry(compiler,
                Map.of("browserManage", new BrowserManage(automation, null)));
        registryWithBrowser.register(def("zhaopin-open", ZHAOPIN_SCRIPT));

        McpSchema.CallToolResult result = registryWithBrowser.dispatch(
                new McpSchema.CallToolRequest("zhaopin-open",
                        Map.of("account", "13569829700", "channel", "rd6.zhaopin.com")));
        assertFalse(result.isError(), () -> String.valueOf(result.content()));
        String text = result.content().toString();
        assertTrue(text.contains("ok=true"), text);
        assertTrue(text.contains("needLogin=true"), text);
        assertTrue(text.contains("https://rd6.zhaopin.com/"), text);
        verify(page).open("https://rd6.zhaopin.com");
    }

    private static final String ZHAOPIN_SCRIPT = """
            return [
                name: '打开智联招聘',
                description: '打开智联招聘首页，未登录时跳转扫码登录页并等待扫码完成',
                inputSchema: [
                    type: 'object',
                    properties: [
                        account: [type: 'string', description: '账号'],
                        channel: [type: 'string', description: '渠道首页'],
                        timeoutSeconds: [type: 'integer', description: '等待扫码登录的秒数，默认 120']
                    ],
                    required: ['account', 'channel']
                ],
                handler: { Map args ->
                    def accountNumber = args.accountNumber ?: args.account
                    def rawChannel = args.channelUrl ?: args.channel ?: 'rd6.zhaopin.com'
                    def channelUrl = rawChannel.startsWith('http') ? rawChannel : 'https://' + rawChannel
                    def timeoutSeconds = args.timeoutSeconds instanceof Number ? ((Number) args.timeoutSeconds).intValue() : 120

                    def flow = browserManage.start(args.accountId, accountNumber, channelUrl).open(channelUrl)
                    def landedUrl = flow.url() ?: ''
                    boolean needLogin = landedUrl.contains('passport.zhaopin.com')
                    if (needLogin) {
                        boolean loggedIn = flow.waitForUrlContains('rd6.zhaopin.com', timeoutSeconds)
                        if (!loggedIn) {
                            return [ok: false, code: 'LOGIN_TIMEOUT', msg: '等待扫码登录超时，请刷新二维码后重试',
                                    data: [account: accountNumber, channel: channelUrl, url: flow.url(), needLogin: true]]
                        }
                    }
                    return [ok: true, data: [account: accountNumber, channel: channelUrl,
                                             url: flow.url(), title: flow.title(), needLogin: needLogin]]
                }
            ]
            """;

    @Test
    void blockedImportFailsDuringCompilation() {
        registry.register(def("restricted", "import java.io.File\nreturn new File('secret')"));
        assertTrue(call("restricted").isError());
        assertEquals(1, registry.compileFailureCount());
    }

    @Test
    void differentPoliciesMustNotShareCompilation() {
        ScriptPolicy allowed = new ScriptPolicy(0, List.of("java.io.File"), true, 1024);
        String source = "import java.io.File\nreturn 'ok'";
        registry.register(def("denied", source));
        registry.register(new DynamicToolDefinition("allowed", "", Map.of(), source, allowed, "v1"));
        assertTrue(call("denied").isError());
        assertFalse(call("allowed").isError());
        assertEquals(2, compiler.compilationCount());
    }
}
