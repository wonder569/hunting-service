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

    @Test void maxCountMustBeExplicitNonNegativeInteger() {
        for (Object value : java.util.Arrays.asList(null, -1, 1.5, "1")) {
            var fixture = new Fixture();
            fixture.args.put("maxCount", value);
            assertThrows(IllegalArgumentException.class, fixture::run);
            assertEquals(List.of(), fixture.events);
        }
    }

    @Test void dryRunVerifiesTargetButDoesNotClickOrReadConversations() {
        var fixture = new Fixture();
        fixture.args.put("maxCount", 0);
        assertResult(fixture.run(), 200, "READY", false);
        assertEquals(List.of("search", "inspect"), fixture.events);
        assertEquals(0, fixture.consumeClicks);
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

    @Test void selectsJobBeforeSearchingAndStopsIfSelectionCannotBeVerified() {
        var preview = new Fixture();
        preview.args.put("maxCount", 0);
        preview.jobSelected = false;
        assertResult(preview.run(), 200, "READY", false);
        assertEquals(List.of("job-menu", "select-job", "search", "inspect"), preview.events);
        assertEquals(0, preview.consumeClicks);

        var missing = new Fixture();
        missing.jobSelected = false;
        missing.fault = "ambiguous job";
        assertResult(missing.run(), 409, "JOB_NOT_VERIFIED", false);
        assertFalse(missing.events.contains("search"));
        assertEquals(0, missing.consumeClicks);
    }

    @Test void batchStopsOnUnknownOrWhenNoUnprocessedCandidateRemains() {
        var unknown = new Fixture();
        unknown.args.put("maxCount", 3);
        unknown.fault = "lost receipt";
        assertResult(unknown.run(), 504, "SUBMISSION_UNKNOWN", true);
        assertEquals(1, unknown.consumeClicks);

        var exhausted = new Fixture();
        exhausted.args.put("maxCount", 3);
        exhausted.snapshots.add(snapshot(List.of(row("new"))));
        var partial = exhausted.run();
        assertResult(partial, 409, "CANDIDATE_NOT_VERIFIED", true);
        assertEquals(1, partial.get("attemptedCount"));
        assertEquals(1, ((List<?>) partial.get("results")).size());
        assertEquals(1, exhausted.consumeClicks);
    }

    @Test void requestedFiltersAreAppliedAndUnreadableStatePreventsConsumption() {
        var preview = new Fixture();
        preview.args.putAll(Map.of("hasVisited", "true", "hasChatted", "false", "maxCount", 0));
        assertResult(preview.run(), 200, "READY", false);
        assertEquals(Map.of("我已看", true, "我已聊", false), preview.filters);

        var missing = new Fixture();
        missing.args.put("hasChatted", "true");
        missing.fault = "missing filter";
        assertResult(missing.run(), 409, "SEARCH_FILTER_NOT_VERIFIED", false);
        assertEquals(0, missing.consumeClicks);
    }

    @Test void scansLaterWindowsButNeverClicksWhenTargetIsMissing() {
        var later = new Fixture();
        later.targetWindow = 2;
        assertResult(later.run(), 200, "CHAT_CONFIRMED", true);
        assertEquals(2, later.window);
        assertEquals(1, later.consumeClicks);

        var missing = new Fixture();
        missing.targetWindow = 3;
        assertResult(missing.run(), 409, "CANDIDATE_NOT_VERIFIED", false);
        assertEquals(2, missing.window);
        assertEquals(0, missing.consumeClicks);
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
        assertEquals(1, response.get("attemptedCount"));
        var first = (Map<?, ?>) ((List<?>) response.get("results")).getFirst();
        assertEquals("new", first.get("conversationId"));
        assertEquals("message-1", ((Map<?, ?>) first.get("message")).get("msgId"));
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
                    get id() { return this.getAttribute('id'); }
                    closest(sel) {
                        if (sel === 'card') return this.card ? this : this.parent?.closest(sel);
                        return this.disabled ? this : null;
                    }
                    querySelectorAll(sel) {
                        return this.children.flatMap(el => [el, ...el.querySelectorAll('*')])
                            .filter(el => sel === '*' || (sel.startsWith('.no_interested_div') ? el.marker : el.control));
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
                assert.deepEqual(run(false), {status: 'READY', jobId: 'j1'});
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

                const marker = new Element({id: 'no_interested_123'});
                marker.marker = true;
                const fallbackCard = new Element({}, '', [name, button, marker]);
                fallbackCard.card = true;
                cards = [fallbackCard];
                const previewFallback = () => inspect(location.origin + location.pathname, 'input', 'keyword', 'card',
                    'Candidate', '123', 'Developer', 'j1', false);
                assert.deepEqual(previewFallback(), {status: 'READY', jobId: 'j1'});
                fallbackCard.attrs['data-resume-id'] = '456';
                assert.equal(previewFallback(), 'CANDIDATE_NOT_VERIFIED');
                delete fallbackCard.attrs['data-resume-id'];
                marker.attrs.id = 'no_interested_456';
                assert.equal(previewFallback(), 'CANDIDATE_NOT_VERIFIED');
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
        final Map<String, Object> args = new HashMap<>(Map.of("account", "test", "keyword", "Java", "jobName", "开发", "maxCount", 1));
        final List<String> events = new ArrayList<>();
        final Queue<Map<String, Object>> snapshots = new ArrayDeque<>(List.of(snapshot(List.of()), snapshot(List.of(row("new")))));
        boolean browserScope;
        boolean jobSelected = true;
        int consumeClicks;
        int window;
        int targetWindow;
        final Map<String, Boolean> filters = new HashMap<>(Map.of("我已看", false, "我已聊", true));
        final BrowserOperate iteratorHost = new BrowserOperate(null);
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
            if (selector.equals(".talent_search_head .cur_selected_job_tag_content")) {
                events.add("job-menu");
                return;
            }
            assertEquals("#talent-search-vtop .talent_search_head .ai-search-input-wrapper button", selector);
            events.add("search");
        }
        public boolean waitNetworkIdle(long timeout) { return true; }
        public Object waitUntil(Closure<?> predicate, long timeout) { return predicate.call(); }
        public void warn(String format, Object arg) { }
        public void randomWait(long min, long max) { }

        public java.util.Iterator<String> virtualListIterator(int limit, int maxAdvances,
                java.util.function.Function<Fixture, List<String>> read,
                java.util.function.Function<String, ?> key, java.util.function.Predicate<Integer> advance) {
            return iteratorHost.virtualListIterator(limit, maxAdvances, ignored -> read.apply(this), key, advance);
        }

        public Object executeScript(String js, Object... params) {
            assertTrue(browserScope);
            if (js.startsWith("return document.querySelector")) return "Java";
            if (js.startsWith("return [...document.querySelectorAll")) return true;
            if (params.length == 4 && js.contains("input.checked")) {
                if (fault.equals("missing filter")) return null;
                String label = (String) params[1];
                assertEquals(!label.equals("我已聊"), ((String) params[0]).contains("[value=\"2\"]"));
                if (Boolean.TRUE.equals(params[3])) filters.put(label, (Boolean) params[2]);
                return filters.get(label);
            }
            if (params.length == 2 && js.contains("controls.length")) return jobSelected;
            if (params.length == 1 && js.contains(".job-item-name")) {
                assertEquals("开发", params[0]);
                if (fault.equals("ambiguous job")) return false;
                events.add("select-job");
                return jobSelected = true;
            }
            if (params.length == 1 && js.contains("data-resume-id")) {
                return window == targetWindow ? List.of(Map.of("resumeId", "r1", "name", "张三")) : List.of();
            }
            if (params.length == 1 && js.contains("scrollTo")) {
                if (window == 2) return false;
                window++;
                return true;
            }
            if (params.length == 5) {
                events.add("panel");
                assertEquals(List.of("new", "r1", "j1", "开发", "message-1"), List.of(params));
                assertTrue(js.contains("#IMMessageList"));
                return !fault.equals("unbound panel");
            }
            assertEquals(9, params.length);
            inspectJs = js;
            assertEquals(List.of("张三", "r1", "开发"), java.util.Arrays.asList(params).subList(4, 7));
            assertEquals(Boolean.TRUE.equals(params[8]) ? "j1" : null, params[7]);
            assertTrue(js.contains("data-resume-id") && js.contains("data-job-id"));
            if (!Boolean.TRUE.equals(params[8])) {
                events.add("inspect");
                return preflight.equals("READY") ? Map.of("status", "READY", "jobId", "j1") : preflight;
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
