import groovy.transform.Field

import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

@Field private static final Set<String> ACTIVE_ACCOUNTS = ConcurrentHashMap.newKeySet()

return [
    name: 'qcwy_chat_start',
    description: '前程无忧-按招聘职位和搜索结果发起Hi聊。maxCount 为 0 时只预检；提交结果不明时停止。',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号（手机号）'],
            keyword: [type: 'string', description: '人才搜索条件，不作为身份或职位证据'],
            jobName: [type: 'string', description: '招聘职位名称，精确匹配'],
            maxCount: [type: 'integer', minimum: 0, description: '最多尝试扣道具的次数；0 只预检'],
            channel: [type: 'string', description: '前程无忧渠道首页地址'],
            hasVisited: [type: 'string', enum: ['true', 'false'], description: 'true 排除已浏览，false 关闭该过滤；不传保持页面设置'],
            hasChatted: [type: 'string', enum: ['true', 'false'], description: 'true 排除已沟通，false 关闭该过滤；不传保持页面设置'],
            timeout: [type: 'integer', minimum: 0, maximum: 60, default: 20, description: '单步等待超时秒数']
        ],
        required: ['account', 'keyword', 'jobName', 'maxCount']
    ],
    handler: { Map args ->
        def normalize = { value -> value instanceof String ? value.replaceAll(/(?U)\s+/, ' ').trim() : '' }
        def account = args.account?.toString()?.trim()
        def keyword = args.keyword?.toString()?.trim()
        def jobName = normalize(args.jobName)
        def validId = { value -> value instanceof String && value ==~ /[A-Za-z0-9_-]+/ }
        long timeout = (args.timeout == null ? 20 : args.timeout) as long
        if (!account || !keyword || !jobName) throw new IllegalArgumentException('account、keyword、jobName 不能为空')
        if (timeout < 0 || timeout > 60) throw new IllegalArgumentException('timeout 必须在 0～60 秒之间')
        if (!(args.maxCount instanceof Number) || !(args.maxCount.toString() ==~ /(?:0|[1-9][0-9]*)/) || args.maxCount > Integer.MAX_VALUE) {
            throw new IllegalArgumentException('maxCount 必填，必须为非负整数')
        }
        int maxCount = args.maxCount as int
        def result = { int code, String status, Map details -> [code: code, ok: code == 200, status: status, jobName: jobName] + details }
        def refused = { int code, String status -> result(code, status, [consumeAttempted: false]) }

        def channel = args.channel ?: 'https://ehire.51job.com'
        if (channel != 'https://ehire.51job.com' && channel != 'https://ehire.51job.com/') {
            throw new IllegalArgumentException('channel 必须为前程无忧渠道首页')
        }
        channel = channel.replaceFirst('/$', '')
        def searchUrl = channel + '/Revision/talent/search'
        def input = '#talent-search-vtop .talent_search_head .ai-search-input-wrapper input'
        def searchButton = '#talent-search-vtop .talent_search_head .ai-search-input-wrapper button'
        def item = '.virtual_list [role="group"] [role="listItem"]'
        def filters = [
            hasVisited: ['#talent_search_sort_bar_operate_wrapper input[type="checkbox"][value="2"]', '我已看'],
            hasChatted: ['#talent_search_sort_bar_operate_wrapper #sort_bar_chat_filter_wrapper input[type="checkbox"]', '我已聊']
        ].findAll { key, spec -> args[key] != null }
        if (filters.keySet().any { !(args[it] in ['true', 'false']) }) {
            throw new IllegalArgumentException('hasVisited 和 hasChatted 必须为字符串 true 或 false')
        }
        def filterState = '''
            const [selector, text, desired, apply] = arguments;
            const inputs = [...document.querySelectorAll(selector)];
            if (inputs.length !== 1) return null;
            const input = inputs[0];
            const label = input.closest('label');
            if (label?.querySelector('.el-checkbox__label')?.textContent.trim() !== text ||
                !label.getClientRects().length || input.disabled || label.classList.contains('is-disabled')) return null;
            if (apply && input.checked !== desired) input.click();
            return input.checked;
        '''
        def jobControl = '.talent_search_head .cur_selected_job_tag_content'
        def selectedJob = '''
            const [selector, name] = arguments;
            const controls = [...document.querySelectorAll(selector)].filter(el => el.getClientRects().length > 0);
            return controls.length === 1 && controls[0].innerText.replace(/\\s+/g, ' ').trim() === name;
        '''
        def chooseJob = '''
            const name = arguments[0];
            const rows = [...document.querySelectorAll('.talent_search_select_job_dropdown .job-item')].filter(el =>
                el.getClientRects().length > 0 && getComputedStyle(el).visibility === 'visible' &&
                el.querySelector('.job-item-name')?.innerText.replace(/\\s+/g, ' ').trim() === name);
            if (rows.length !== 1 || rows[0].closest('[aria-disabled="true"], [inert], .is-disabled')) return false;
            rows[0].click();
            return true;
        '''
        def cardId = '''
            function resumeIdOfCard(card) {
                const explicit = card.getAttribute('data-resume-id');
                const markers = [...card.querySelectorAll('.no_interested_div[id^="no_interested_"]')];
                if (!markers.length) return explicit;
                const suffix = markers.length === 1 ? /^no_interested_([0-9]+)$/.exec(markers[0].id)?.[1] : null;
                return suffix && (!explicit || explicit === suffix) ? suffix : null;
            }
        '''
        def readWindow = cardId + '''
            return [...document.querySelectorAll(arguments[0])].filter(card =>
                card.getClientRects().length > 0 && getComputedStyle(card).visibility === 'visible').map(card => ({
                    resumeId: resumeIdOfCard(card),
                    name: card.querySelector('.info_content .userinfo .name')?.innerText.replace(/\\s+/g, ' ').trim()
                }));
        '''
        def scrollWindow = '''
            const card = document.querySelector(arguments[0]);
            if (!card) return false;
            let container = card.parentElement;
            while (container) {
                if (/^(auto|scroll|overlay)$/.test(getComputedStyle(container).overflowY) &&
                    container.scrollHeight > container.clientHeight + 1) break;
                container = container.parentElement;
            }
            container = container || document.scrollingElement;
            if (!container || container.clientHeight <= 0) return false;
            const before = container.scrollTop;
            const bottom = container.scrollHeight - container.clientHeight;
            if (bottom - before <= 1) return false;
            container.scrollTo({top: Math.min(bottom, before + Math.max(1, Math.floor(container.clientHeight * 0.8))), behavior: 'instant'});
            return container.scrollTop > before;
        '''
        // 只采信明确绑定到卡片/扣道具控件的属性。不能用搜索词、卡片的工作经历、全页文本推断招聘职位。
        // 虚拟列表会回收节点；验证和点击在同一次同步 DOM 执行中完成，不保存标记或按坐标再次点击。
        def inspect = cardId + '''
            const [url, input, keyword, item, name, resumeId, jobName, jobId, consume] = arguments;
            const norm = s => (s || '').replace(/\\s+/g, ' ').trim();
            const visible = el => el.getClientRects().length > 0 && getComputedStyle(el).visibility === 'visible';
            if (location.origin + location.pathname !== url || document.querySelector(input)?.value !== keyword)
                return 'SEARCH_INPUT_MISMATCH';
            const cards = [...document.querySelectorAll(item)].filter(visible);
            const matching = cards.filter(card => resumeIdOfCard(card) === resumeId);
            if (matching.length > 1) return 'CANDIDATE_AMBIGUOUS';
            if (matching.length !== 1 || ![...matching[0].querySelectorAll('*')].some(el => visible(el) &&
                el.closest(item) === matching[0] && norm(el.innerText) === name &&
                ![...el.children].some(child => visible(child) && norm(child.innerText) === name)))
                return 'CANDIDATE_NOT_VERIFIED';
            const actions = [...matching[0].querySelectorAll('button, a, [role="button"]')].filter(el =>
                visible(el) && el.closest(item) === matching[0] && /^立即hi聊$/i.test(norm(el.innerText).replace(/\\s/g, '')));
            if (actions.length !== 1) return 'HI_CHAT_UNAVAILABLE';
            const button = actions[0];
            const boundJobId = button.getAttribute('data-job-id');
            if (!/^[A-Za-z0-9_-]+$/.test(boundJobId || '') || (jobId != null && boundJobId !== jobId) ||
                norm(button.getAttribute('data-job-name')) !== jobName)
                return 'JOB_NOT_VERIFIED';
            if (!(button instanceof HTMLElement) || button.closest(':disabled, [aria-disabled="true"], .is-disabled, .disabled, [inert]') ||
                getComputedStyle(button).pointerEvents === 'none') return 'HI_CHAT_UNAVAILABLE';
            if (!consume) return {status: 'READY', jobId: boundJobId};
            const rect = button.getBoundingClientRect();
            const hit = document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2);
            if (!hit || !button.contains(hit)) return 'HI_CHAT_UNAVAILABLE';
            const clickedAt = Date.now();
            button.click();
            return {status: 'CLICK_DISPATCHED', clickedAt};
        '''
        def readbackTarget = '''
            const [cid, resumeId, jobId, jobName, msgId] = arguments;
            const norm = s => (s || '').replace(/\\s+/g, ' ').trim();
            const visible = el => el.getClientRects().length > 0 && getComputedStyle(el).visibility === 'visible';
            const rows = [...document.querySelectorAll('.im-chat-content .conversation-list .list-item.selected')].filter(visible);
            if (rows.length !== 1) return false;
            const row = rows[0];
            if (row.getAttribute('data-conversation-id') !== cid || row.getAttribute('data-resume-id') !== resumeId ||
                row.getAttribute('data-job-id') !== jobId || norm(row.querySelector('span.jobname')?.textContent) !== jobName)
                return false;
            const panels = [...document.querySelectorAll('#IMMessageList')].filter(visible);
            if (panels.length !== 1 || panels[0].getAttribute('data-conversation-id') !== cid) return false;
            const messages = [...panels[0].querySelectorAll(':scope > .im-message-item')].filter(el => el.id === msgId);
            return messages.length === 1 && !!messages[0].querySelector(':scope > .message-item.mine');
        '''
        def call = { String name, Map extra ->
            def payload = tools.call(name, [account: account, channel: channel, timeout: timeout] + extra)
            payload instanceof Map && payload.ok == Boolean.TRUE ? payload : null
        }
        def snapshot = { ->
            def data = call('qcwy_chat_list', [scope: 'all', limit: 200])
            def rows = data?.conversations
            if (data?.scope != 'all' || data.truncated != Boolean.FALSE || !(rows instanceof List) ||
                    data.total != rows.size() || data.returned != rows.size() ||
                    rows.any { !(it instanceof Map) || !validId(it.conversationId) || !normalize(it.username) } ||
                    rows.collect { it.conversationId }.toSet().size() != rows.size()) return null
            return rows
        }
        def readMessageTime = { message ->
            // 列表可能只包含已渲染的会话。仅凭新出现的会话ID无法排除未加载的旧会话，
            // 因此还要求首条发出消息自带可比较的绝对时间；不使用列表预览/会话时间或模糊的本地时间。
            try {
                return OffsetDateTime.parse(normalize(message.time)).toInstant()
            } catch (DateTimeParseException ignored) {
                return null
            }
        }

        def consumed = []
        def seen = new HashSet()
        def runOne = {
            boolean attempted = false
            String candidateName = null
            String resumeId = null
            String jobId = null
            def resultForRow = { int code, String status, Map details ->
                result(code, status, [candidateName: candidateName, resumeId: resumeId, jobId: jobId] + details)
            }
            String conversationId = null
            Instant clickStarted = null
            def unknown = { -> resultForRow(504, 'SUBMISSION_UNKNOWN', [consumeAttempted: true, conversationId: conversationId,
                hint: '可能已扣除道具。请先核对人才沟通列表及道具余额，不要自动重试。']) }
            try {
                def beforeIds = [] as Set
                def existingNames = [] as Set
                if (maxCount > 0) {
                    def before
                    try {
                        before = snapshot()
                    } catch (CancellationException | InterruptedException e) {
                        throw e
                    } catch (Exception e) {
                        log.warn('立即Hi聊获取基线失败，异常类型={}', e.class.simpleName)
                        return refused(409, 'CHAT_BASELINE_UNAVAILABLE')
                    }
                    if (before == null) return refused(409, 'CHAT_BASELINE_UNAVAILABLE')
                    existingNames = before.collect { normalize(it.username) }.toSet()
                    beforeIds = before.collect { it.conversationId }.toSet()
                }

                def searchResult = browserManage.with(account, channel) { op ->
                    op.open(searchUrl)
                    if (op.currentUrl().split('[?#]', 2)[0].endsWith('/Revision/login'))
                        return refused(401, 'LOGIN_REQUIRED')
                    if (!op.waitElement(input, timeout)) return refused(409, 'SEARCH_INPUT_NOT_FOUND')
                    def jobMatches = { op.executeScript(selectedJob, jobControl, jobName) == Boolean.TRUE }
                    if (!jobMatches()) {
                        if (!op.waitElement(jobControl, timeout)) return refused(409, 'JOB_NOT_VERIFIED')
                        op.click(jobControl, timeout)
                        if (!op.waitElement('.talent_search_select_job_dropdown .job-item .job-item-name', timeout) ||
                            op.executeScript(chooseJob, jobName) != Boolean.TRUE || !op.waitUntil(jobMatches, timeout)) {
                            return refused(409, 'JOB_NOT_VERIFIED')
                        }
                    }
                    op.input(input, keyword, timeout)
                    if (op.executeScript('return document.querySelector(arguments[0])?.value;', input) != keyword)
                        return refused(409, 'SEARCH_INPUT_MISMATCH')
                    op.click(searchButton, timeout)
                    if (!op.waitNetworkIdle(timeout) || !op.waitUntil({
                        op.executeScript('return [...document.querySelectorAll(arguments[0])].some(el => el.getClientRects().length > 0);',
                            item + ', .list-box .empty') == Boolean.TRUE
                    }, timeout)) return refused(504, 'SEARCH_NOT_READY')

                    def filtersMatch = { boolean apply ->
                        filters.every { key, spec ->
                            boolean desired = args[key] == 'true'
                            op.executeScript(filterState, spec[0], spec[1], desired, apply) == desired
                        }
                    }
                    for (def entry : filters.entrySet()) {
                        def spec = entry.value
                        boolean desired = args[entry.key] == 'true'
                        if (op.executeScript(filterState, spec[0], spec[1], desired, true) == null ||
                                !op.waitNetworkIdle(timeout)) return refused(409, 'SEARCH_FILTER_NOT_VERIFIED')
                    }
                    if (!op.waitUntil({ filtersMatch(false) }, timeout)) return refused(409, 'SEARCH_FILTER_NOT_VERIFIED')

                    long scanStarted = System.nanoTime()
                    long scanBudget = java.util.concurrent.TimeUnit.SECONDS.toNanos(timeout)
                    def iterator = op.virtualListIterator(Integer.MAX_VALUE, 12,
                        { browser -> browser.executeScript(readWindow, item) },
                        { row -> validId(row.resumeId) && normalize(row.name) ? row.resumeId : null },
                        { round ->
                            if (System.nanoTime() - scanStarted >= scanBudget ||
                                op.executeScript(scrollWindow, item) != Boolean.TRUE) return false
                            op.randomWait(200, 350)
                            return true
                        })
                    def inspectTarget = { boolean consume ->
                        op.executeScript(inspect, searchUrl, input, keyword, item, candidateName, resumeId, jobName, jobId, consume)
                    }
                    def rejections = ['SEARCH_INPUT_MISMATCH', 'CANDIDATE_NOT_VERIFIED', 'CANDIDATE_AMBIGUOUS',
                        'JOB_NOT_VERIFIED', 'HI_CHAT_UNAVAILABLE']
                    def state = null
                    def lastRejection = 'CANDIDATE_NOT_VERIFIED'
                    while (iterator.hasNext()) {
                        def row = iterator.next()
                        if (!seen.add(row.resumeId)) continue
                        candidateName = normalize(row.name)
                        resumeId = row.resumeId
                        jobId = null
                        if (existingNames.contains(candidateName)) {
                            lastRejection = 'EXISTING_CONVERSATION'
                            continue
                        }
                        state = inspectTarget(false)
                        if (state instanceof Map && state.status == 'READY' && validId(state.jobId)) {
                            jobId = state.jobId
                            break
                        }
                        lastRejection = state in rejections ? state : 'TARGET_NOT_VERIFIED'
                        state = null
                    }
                    if (state == null) return refused(409, lastRejection)
                    if (maxCount == 0) return resultForRow(200, 'READY', [consumeAttempted: false])

                    if (!jobMatches()) return refused(409, 'JOB_NOT_VERIFIED')
                    if (!filtersMatch(false)) return refused(409, 'SEARCH_FILTER_NOT_VERIFIED')
                    def sentToBrowserAt = Instant.ofEpochMilli(System.currentTimeMillis())
                    attempted = true // 调用抛错或回执丢失时，无法断言浏览器没有收到点击。
                    state = inspectTarget(true)
                    if (state in rejections) {
                        attempted = false
                        return refused(409, state)
                    }
                    if (!(state instanceof Map) || state.status != 'CLICK_DISPATCHED' ||
                            !(state.clickedAt instanceof Number)) return unknown()
                    clickStarted = Instant.ofEpochMilli(state.clickedAt.longValue())
                    if (clickStarted.isBefore(sentToBrowserAt) || clickStarted.isAfter(Instant.now()) ||
                            !op.waitNetworkIdle(timeout)) return unknown()
                    return null
                }
                if (searchResult != null) return searchResult

                // 组合工具必须在 browserManage.with 之外；此后的所有操作均为回读。
                def after = snapshot()
                if (after == null) return unknown()
                def matches = after.findAll { normalize(it.username) == candidateName }
                if (matches.size() != 1 || normalize(matches[0].jobName) != jobName ||
                        beforeIds.contains(matches[0].conversationId)) return unknown()
                conversationId = matches[0].conversationId
                def chat = call('qcwy_chat_read', [conversationId: conversationId, maxMessages: 10])
                if (chat?.panelMatched != Boolean.TRUE || chat.conversationId != conversationId ||
                        normalize(chat.username) != candidateName ||
                        !(normalize(chat.chatWith) in ['发送给' + candidateName, '发送给 ' + candidateName])) return unknown()
                def messages = chat.messages
                if (chat.truncated != Boolean.FALSE || !(messages instanceof List) ||
                        chat.total != messages.size() || chat.returned != messages.size() ||
                        messages.any { !(it instanceof Map) }) return unknown()
                def human = messages.findAll { it.from in ['mine', 'other'] }
                if (!human || human[0].from != 'mine' || human.count { it.from == 'mine' } != 1) return unknown()
                def message = human[0]
                if (!(message.msgId instanceof String) || !normalize(message.msgId) || !normalize(message.text) ||
                        messages.count { it.msgId == message.msgId } != 1) return unknown()
                def messageTime = readMessageTime(message)
                if (messageTime == null || !messageTime.isAfter(clickStarted) || messageTime.isAfter(Instant.now())) return unknown()
                def panelVerified = browserManage.with(account, channel) { op ->
                    op.executeScript(readbackTarget, conversationId, resumeId, jobId, jobName, message.msgId) == Boolean.TRUE
                }
                if (!panelVerified) return unknown()
                return resultForRow(200, 'CHAT_CONFIRMED', [consumeAttempted: true, conversationId: conversationId, message: message])
            } catch (CancellationException | InterruptedException e) {
                throw e
            } catch (Exception e) {
                if (!attempted) throw e
                log.warn('立即Hi聊提交后未能核实结果，异常类型={}', e.class.simpleName)
                return unknown()
            }
        }

        if (!ACTIVE_ACCOUNTS.add(account)) return refused(409, 'CHAT_START_IN_PROGRESS')
        try {
            if (maxCount == 0) return runOne()
            while (consumed.size() < maxCount) {
                def outcome = runOne()
                if (outcome.status != 'CHAT_CONFIRMED') {
                    return outcome + [consumeAttempted: outcome.consumeAttempted || !consumed.isEmpty(),
                        attemptedCount: consumed.size() + (outcome.consumeAttempted ? 1 : 0), results: consumed]
                }
                consumed << outcome
            }
            return result(200, 'CHAT_CONFIRMED', [consumeAttempted: true, attemptedCount: consumed.size(), results: consumed])
        } finally {
            ACTIVE_ACCOUNTS.remove(account)
        }
    }
]
