package com.rfkj.huntingnode.runtime;

import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Queue;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;

class QcwyChatStartTest {
    private static final String URL = "https://ehire.51job.com/Revision/talent/search";
    private static final Instant OLD_TIME = Instant.parse("2020-01-01T00:00:00Z");
    private static GroovyClassLoader loader;
    private static Class<?> scriptClass;

    @BeforeAll static void compile() throws Exception {
        loader = new GroovyClassLoader(QcwyChatStartTest.class.getClassLoader());
        scriptClass = loader.parseClass(Path.of("groovy", "qcwy_chat_start.groovy").toFile());
    }

    @AfterAll static void close() throws Exception { loader.close(); }

    @Test void missingEvidenceIsRejectedBeforeOpeningBrowserOrReadingBaseline() {
        for (String field : List.of("resumeId", "jobId", "jobName")) {
            var fixture = new Fixture();
            fixture.args.put(field, "  ");
            assertResult(fixture.run(), 409, field.equals("resumeId") ? "CANDIDATE_EVIDENCE_REQUIRED" : "JOB_EVIDENCE_REQUIRED", false);
            assertEquals(List.of(), fixture.events);
        }
    }

    @Test void dryRunVerifiesTargetButDoesNotClickOrReadConversations() {
        for (Object authorization : List.of(false, "true")) {
            var fixture = new Fixture();
            fixture.args.put("confirmConsume", authorization);
            assertResult(fixture.run(), 200, "READY", false);
            assertEquals(List.of("search", "inspect"), fixture.events);
            assertEquals(0, fixture.consumeClicks);
        }
    }

    @Test void candidateJobAndControlMustAllBeVerifiedBeforeConsuming() {
        for (String state : List.of("CANDIDATE_NOT_VERIFIED", "CANDIDATE_AMBIGUOUS", "JOB_NOT_VERIFIED", "HI_CHAT_UNAVAILABLE")) {
            var fixture = new Fixture();
            fixture.preflight = state;
            assertResult(fixture.run(), 409, state, false);
            assertEquals(List.of("list", "search", "inspect"), fixture.events);
            assertEquals(0, fixture.consumeClicks);
        }
    }

    @Test void refusesWhenIdentityChangesBetweenPreflightAndTheClick() {
        var fixture = new Fixture();
        fixture.dispatch = "JOB_NOT_VERIFIED";
        assertResult(fixture.run(), 409, "JOB_NOT_VERIFIED", false);
        assertEquals(List.of("list", "search", "inspect", "recheck"), fixture.events);
        assertEquals(0, fixture.consumeClicks);
    }

    @Test void unsafeBaselineAndExistingConversationPreventClick() {
        for (Map<String, Object> bad : List.of(
                Map.<String, Object>of("ok", true),
                snapshot(List.of(row(""))),
                snapshot(List.of(row("old"), row("old"))),
                changed(snapshot(List.of()), "truncated", true),
                changed(snapshot(List.of()), "total", 1))) {
            var fixture = new Fixture();
            fixture.snapshots.clear();
            fixture.snapshots.add(bad);
            assertResult(fixture.run(), 409, "CHAT_BASELINE_UNAVAILABLE", false);
            assertEquals(List.of("list"), fixture.events);
        }
        var fixture = new Fixture();
        fixture.snapshots.clear();
        fixture.snapshots.add(snapshot(List.of(changed(row("old"), "jobName", "其他职位"))));
        assertResult(fixture.run(), 409, "EXISTING_CONVERSATION", false);
        assertEquals(0, fixture.consumeClicks);
    }

    @Test void onlyOneClickAndNewConversationWithVerifiedFirstOutgoingMessageConfirms() {
        var fixture = new Fixture();
        var response = fixture.run();
        assertResult(response, 200, "CHAT_CONFIRMED", true);
        assertEquals("new", response.get("conversationId"));
        assertEquals("message-1", ((Map<?, ?>) response.get("message")).get("msgId"));
        assertEquals(List.of("list", "search", "inspect", "recheck", "consume", "list", "read", "panel"), fixture.events);
        assertEquals(1, fixture.consumeClicks);
    }

    @Test void oldConversationIdAmbiguousListAndWrongJobRemainUnknownWithoutReadingOrRetrying() {
        for (List<Map<String, Object>> rows : List.of(List.<Map<String, Object>>of(), List.of(row("old")),
                List.of(row("new"), row("another")), List.of(changed(row("new"), "jobName", "开发助理")))) {
            var fixture = new Fixture();
            fixture.snapshots.clear();
            fixture.snapshots.add(snapshot(List.of(changed(row("old"), "username", "旧会话"))));
            fixture.snapshots.add(snapshot(rows));
            assertResult(fixture.run(), 504, "SUBMISSION_UNKNOWN", true);
            assertFalse(fixture.events.contains("read"));
            assertEquals(1, fixture.consumeClicks);
        }
    }

    @Test void oldUnverifiableOrNonUniqueMessageAndMismatchedPanelRemainUnknown() {
        for (String fault : List.of("old", "ambiguous time", "future", "other", "duplicate", "empty id", "truncated", "wrong conversation", "similar name", "unbound panel")) {
            var fixture = new Fixture();
            fixture.fault = fault;
            var response = fixture.run();
            assertResult(response, 504, "SUBMISSION_UNKNOWN", true);
            assertEquals("new", response.get("conversationId"));
            assertEquals(1, fixture.consumeClicks);
        }
    }

    @Test void lostClickReceiptAndReadFailureAreUnknownAndDoNotRetry() {
        for (String fault : List.of("lost receipt", "read failure")) {
            var fixture = new Fixture();
            fixture.fault = fault;
            assertResult(fixture.run(), 504, "SUBMISSION_UNKNOWN", true);
            assertEquals(1, fixture.consumeClicks);
            assertEquals(1, fixture.events.stream().filter("recheck"::equals).count());
        }
    }

    @Test void cancellationIsPropagatedAndReleasesAccountGuard() {
        var cancelled = new Fixture();
        cancelled.fault = "cancelled";
        assertThrows(CancellationException.class, cancelled::run);
        assertEquals(1, cancelled.consumeClicks);
        assertResult(new Fixture().run(), 200, "CHAT_CONFIRMED", true);
    }

    @Test void concurrentConfirmedStartOnSameAccountIsRejected() {
        var outer = new Fixture();
        var other = new Fixture();
        outer.duringClick = () -> assertResult(other.run(), 409, "CHAT_START_IN_PROGRESS", false);
        assertResult(outer.run(), 200, "CHAT_CONFIRMED", true);
        assertEquals(List.of(), other.events);
    }

    @Test void actualDomGuardRejectsWeakEvidenceAndRechecksBeforeClick() throws Exception {
        var fixture = new Fixture();
        assertResult(fixture.run(), 200, "CHAT_CONFIRMED", true);
        Process node;
        try {
            node = new ProcessBuilder("node", "-").redirectErrorStream(true).start();
        } catch (IOException missingNode) {
            Assumptions.abort("Node.js unavailable for offline JavaScript test");
            return;
        }
        String test = "const inspect = function () {\n" + fixture.inspectJs + "\n};\n" + """
                const assert = require('node:assert/strict');
                class Element {
                    constructor(attrs = {}, text = '', children = []) {
                        Object.assign(this, {attrs, innerText: text, children});
                        for (const child of children) child.parent = this;
                    }
                    getClientRects() { return this.hidden ? [] : [this.getBoundingClientRect()]; }
                    getBoundingClientRect() { return {left: 0, top: 0, width: 10, height: 10}; }
                    getAttribute(name) { return this.attrs[name] ?? null; }
                    closest(sel) {
                        if (sel === 'card') return this.card ? this : this.parent?.closest(sel);
                        return this.disabled ? this : null;
                    }
                    querySelectorAll(sel) {
                        return this.children.flatMap(el => [el, ...el.querySelectorAll('*')])
                            .filter(el => sel === '*' || el.control);
                    }
                    contains(el) { return el === this || this.querySelectorAll('*').includes(el); }
                    click() { clicks++; }
                }
                global.HTMLElement = Element;
                global.getComputedStyle = () => ({visibility: 'visible', pointerEvents: 'auto'});
                global.location = {origin: 'https://offline.invalid', pathname: '/search'};
                const name = new Element({}, 'Candidate');
                const button = new Element({}, '立即Hi聊');
                button.control = true;
                const card = new Element({}, '', [name, new Element({}, 'Developer'), button]);
                card.card = true;
                let clicks = 0, cards = [card], hit = button;
                global.document = {
                    querySelector: () => ({value: 'keyword'}), querySelectorAll: () => cards, elementFromPoint: () => hit
                };
                const run = consume => inspect(location.origin + location.pathname, 'input', 'keyword', 'card',
                    'Candidate', 'r1', 'Developer', 'j1', consume);
                assert.equal(run(true), 'CANDIDATE_NOT_VERIFIED');
                card.attrs['data-resume-id'] = 'r1';
                assert.equal(run(true), 'JOB_NOT_VERIFIED');
                button.attrs = {'data-job-id': 'j1', 'data-job-name': 'Developer Assistant'};
                assert.equal(run(true), 'JOB_NOT_VERIFIED');
                button.attrs['data-job-name'] = 'Developer';
                cards = [card, new Element({'data-resume-id': 'r1'})];
                assert.equal(run(true), 'CANDIDATE_AMBIGUOUS');
                cards = [card];
                assert.equal(run(false), 'READY');
                card.attrs['data-resume-id'] = 'recycled';
                assert.equal(run(true), 'CANDIDATE_NOT_VERIFIED');
                card.attrs['data-resume-id'] = 'r1';
                button.disabled = true;
                assert.equal(run(true), 'HI_CHAT_UNAVAILABLE');
                button.disabled = false;
                hit = name;
                assert.equal(run(true), 'HI_CHAT_UNAVAILABLE');
                assert.equal(clicks, 0);
                hit = button;
                assert.equal(run(true).status, 'CLICK_DISPATCHED');
                assert.equal(clicks, 1);
                """;
        try (var stdin = node.getOutputStream()) { stdin.write(test.getBytes(StandardCharsets.UTF_8)); }
        String output = new String(node.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, node.waitFor(), output);
    }

    static void assertResult(Map<?, ?> response, int code, String status, boolean attempted) {
        assertEquals(status, response.get("status"));
        assertEquals(code, response.get("code"));
        assertEquals(code == 200, response.get("ok"));
        assertEquals(attempted, response.get("consumeAttempted"));
    }

    static Map<String, Object> row(String id) {
        return Map.of("conversationId", id, "username", "张三", "jobName", "开发");
    }

    static Map<String, Object> snapshot(List<Map<String, Object>> rows) {
        return Map.of("ok", true, "scope", "all", "truncated", false, "total", rows.size(), "returned", rows.size(), "conversations", rows);
    }

    static Map<String, Object> changed(Map<String, Object> source, String key, Object value) {
        var copy = new HashMap<>(source);
        copy.put(key, value);
        return copy;
    }

    public static class Fixture {
        final Map<String, Object> args = new HashMap<>(Map.of("account", "test", "keyword", "Java", "candidateName", "张三",
                "resumeId", "r1", "jobName", "开发", "jobId", "j1", "confirmConsume", true));
        final List<String> events = new ArrayList<>();
        final Queue<Map<String, Object>> snapshots = new ArrayDeque<>(List.of(snapshot(List.of()), snapshot(List.of(row("new")))));
        boolean browserScope;
        int consumeClicks;
        String preflight = "READY";
        String dispatch = "CLICK_DISPATCHED";
        String fault = "";
        String inspectJs;
        Runnable duringClick = () -> {};

        Map<?, ?> run() {
            Script script = InvokerHelper.createScript(scriptClass, new Binding(Map.of("browserManage", this, "tools", this, "log", this)));
            var definition = (Map<?, ?>) script.run();
            return (Map<?, ?>) ((Closure<?>) definition.get("handler")).call((Object) args);
        }

        public Object with(String account, String channel, Closure<?> block) {
            assertEquals("test", account);
            assertEquals("https://ehire.51job.com", channel);
            assertFalse(browserScope);
            browserScope = true;
            try { return block.call(this); } finally { browserScope = false; }
        }

        public Object call(String tool, Map<?, ?> params) {
            assertFalse(browserScope);
            if (tool.equals("qcwy_chat_list")) {
                events.add("list");
                assertEquals("all", params.get("scope"));
                return snapshots.remove();
            }
            assertEquals("qcwy_chat_read", tool);
            assertEquals("new", params.get("conversationId"));
            events.add("read");
            if (fault.equals("read failure")) throw new IllegalStateException();
            if (fault.equals("cancelled")) throw new CancellationException();
            // Simulate an asynchronously delivered message, even with a coarse wall clock.
            Instant observedAt = Instant.now();
            while (!Instant.now().isAfter(observedAt)) Thread.onSpinWait();
            var message = Map.<String, Object>of("msgId", fault.equals("empty id") ? "" : "message-1",
                    "text", "你好", "from", fault.equals("other") ? "other" : "mine", "time", switch (fault) {
                        case "old" -> OLD_TIME.toString();
                        case "ambiguous time" -> "10:01";
                        case "future" -> Instant.now().plusSeconds(1).toString();
                        default -> Instant.now().toString();
                    });
            var messages = fault.equals("duplicate") ? List.of(message, message) : List.of(message);
            return Map.of("ok", true, "conversationId", fault.equals("wrong conversation") ? "other" : "new", "username", "张三",
                    "chatWith", fault.equals("similar name") ? "发送给 张三丰" : "发送给 张三", "panelMatched", true,
                    "truncated", fault.equals("truncated"), "total", messages.size(), "returned", messages.size(), "messages", messages);
        }

        public void open(String url) { assertEquals(URL, url); }
        public String currentUrl() { return URL; }
        public boolean waitElement(String selector, long timeout) { return true; }
        public void input(String selector, String keyword, long timeout) { assertEquals("Java", keyword); }
        public void click(String selector, long timeout) {
            assertEquals("#talent-search-vtop .talent_search_head .ai-search-input-wrapper button", selector);
            events.add("search");
        }
        public boolean waitNetworkIdle(long timeout) { return true; }
        public Object waitUntil(Closure<?> predicate, long timeout) { return predicate.call(); }
        public void warn(String format, Object arg) { }

        public Object executeScript(String js, Object... params) {
            assertTrue(browserScope);
            if (js.startsWith("return document.querySelector")) return "Java";
            if (js.startsWith("return [...document.querySelectorAll")) return true;
            if (params.length == 5) {
                events.add("panel");
                assertEquals(List.of("new", "r1", "j1", "开发", "message-1"), List.of(params));
                assertTrue(js.contains("#IMMessageList"));
                return !fault.equals("unbound panel");
            }
            assertEquals(9, params.length);
            inspectJs = js;
            assertEquals(List.of("张三", "r1", "开发", "j1"), List.of(params).subList(4, 8));
            assertTrue(js.contains("data-resume-id") && js.contains("data-job-id"));
            if (!Boolean.TRUE.equals(params[8])) {
                events.add("inspect");
                return preflight;
            }
            events.add("recheck");
            if (dispatch.equals("CLICK_DISPATCHED")) {
                long clickedAt = System.currentTimeMillis();
                consumeClicks++;
                events.add("consume");
                duringClick.run();
                if (fault.equals("lost receipt")) throw new IllegalStateException();
                return Map.of("status", dispatch, "clickedAt", clickedAt);
            }
            return dispatch;
        }
    }
}
