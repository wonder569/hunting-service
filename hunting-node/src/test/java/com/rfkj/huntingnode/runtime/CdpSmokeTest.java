package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.cdpsdk.SystemBrowserResolver;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class CdpSmokeTest {

    @Test
    void cdpEndToEnd() throws Exception {
        Path browser = SystemBrowserResolver.find();
        org.junit.jupiter.api.Assumptions.assumeTrue(browser != null, "未找到系统安装的 Chrome / Edge，跳过 CDP 冒烟测试");
        String chromeBinary = browser.toString();
        String page1 = """
                <!doctype html><html><head><title>Page1</title></head><body>
                <input id="q" value="init"/>
                <button id="btn" onclick="document.getElementById('out').textContent='clicked:'+document.getElementById('q').value">go</button>
                <div id="out"></div>
                <select id="sel"><option value="a">A</option><option value="b">B</option><option value="c">C</option></select>
                <input type="checkbox" id="chk"/>
                <button id="fetchBtn" onclick="fetch('/api/slow')">fetch</button>
                <div style="height:2500px"></div>
                <a id="link" href="/page2">next</a>
                </body></html>
                """;
        String page2 = "<!doctype html><html><head><title>Page2</title></head><body><h1>two</h1></body></html>";

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/api/slow".equals(path)) {
                try {
                    Thread.sleep(600);
                } catch (InterruptedException ignored) {
                }
                byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
                return;
            }
            String html = "/page2".equals(path) ? page2 : page1;
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        Path profile = Files.createTempDirectory("cdp-smoke-profile");
        List<String> extraArgs = Boolean.getBoolean("cdp.headed") ? List.of() : List.of("--headless=new");
        ChromeBrowser page = ChromeBrowser.launch(chromeBinary, profile, 15000, extraArgs);
        page.enableNetwork();
        NetworkMonitor monitor = new NetworkMonitor(page.getConnection(), page.getSessionId(),
                List.of("/push/"), 300, 5000);
        BrowserInstance instance = new BrowserInstance("acc_test", page, base + "/", monitor);
        BrowserSession session = new BrowserSession("acc_test", instance);
        BrowserOperate op = new BrowserOperate(session);
        try {
            assertEquals(base + "/", op.open(base + "/"));
            assertEquals("Page1", op.title());
            assertEquals(false, op.executeScript("return navigator.webdriver"));
            assertEquals(2, ((Number) op.executeScript("return 1 + 1")).intValue());
            assertTrue(op.waitElement("#q", 5));
            assertFalse(op.waitElement("#nope", 1));

            op.input("#q", "hello", 5);
            assertEquals("hello", op.getAttr("#q", "value", 5));
            op.click("#btn", 5);
            assertEquals("clicked:hello", op.getText("#out", 5));

            op.input("#q", "", 5);
            assertEquals("", op.getAttr("#q", "value", 5));

            op.input("#q", "Ab 3!", 5);
            assertEquals("Ab 3!", op.getAttr("#q", "value", 5));
            op.input("#q", "", 5);
            assertEquals("", op.getAttr("#q", "value", 5));

            long waitStart = System.currentTimeMillis();
            op.randomWait(60, 120);
            assertTrue(System.currentTimeMillis() - waitStart >= 55, "randomWait 应等待指定区间");

            assertEquals("a", op.getAttr("#sel", "value", 5));
            assertTrue(op.selectByText("#sel", "B", 5));
            assertEquals("b", op.getAttr("#sel", "value", 5));
            assertTrue(op.selectByValue("#sel", "c", 5));
            assertEquals("c", op.getAttr("#sel", "value", 5));

            assertFalse(op.isChecked("#chk", 5));
            op.click("#chk", 5);
            assertTrue(op.isChecked("#chk", 5));
            assertTrue(op.isEnabled("#chk", 5));

            op.hover("#btn", 5);
            op.scrollIntoView("#link", 5);
            assertTrue(op.pageSource().contains("id=\"btn\""));

            op.executeScript("document.cookie = 'foo=bar; path=/'");
            assertEquals("bar", op.getCookie("foo"));

            op.click("#link", 5);
            assertTrue(op.currentUrl().endsWith("/page2"), "click 后应等待跳转完成: " + op.currentUrl());
            assertEquals("Page2", op.title());
            assertEquals(base + "/", op.back());
            assertEquals("Page1", op.title());
            op.refresh();
            assertEquals("Page1", op.title());

            op.click("#fetchBtn", 5);
            Thread.sleep(150);
            assertTrue(op.pendingRequestCount() >= 1, "应监测到在途请求: " + op.pendingRequestCount());
            long t0 = System.currentTimeMillis();
            assertTrue(op.waitNetworkIdle(5, 200));
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue(elapsed >= 300, "waitNetworkIdle 应等待慢接口完成, elapsed=" + elapsed);
            assertEquals(0, op.pendingRequestCount());

            instance.resetContext();
            assertEquals(base + "/", op.currentUrl());
            assertTrue(page.getWindowHandles().size() >= 1);
        } finally {
            instance.quit();
            server.stop(0);
        }
        assertTrue(page.getConnection().isClosed());
    }
}
