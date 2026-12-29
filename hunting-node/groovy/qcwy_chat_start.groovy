import groovy.transform.Field

import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

@Field private static final Set<String> ACTIVE_ACCOUNTS = ConcurrentHashMap.newKeySet()

return [
    name: 'qcwy_chat_start',
    description: '前程无忧-核对目标简历及招聘职位后发起Hi聊。默认只预检，不扣道具；未确认时不要自动重试。',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号（手机号）'],
            keyword: [type: 'string', description: '人才搜索条件，不作为身份或职位证据'],
            candidateName: [type: 'string', description: '候选人姓名，精确匹配'],
            resumeId: [type: 'string', description: '目标渠道简历ID，必须与搜索卡片的 data-resume-id 一致'],
            jobName: [type: 'string', description: '招聘职位名称，精确匹配'],
            jobId: [type: 'string', description: '招聘职位ID，必须与Hi聊按钮绑定的 data-job-id 一致'],
            confirmConsume: [type: 'boolean', default: false, description: '明确授权消耗聊天道具；仅 true 才点击立即Hi聊'],
            timeout: [type: 'integer', minimum: 1, maximum: 60, default: 20, description: '单步等待超时秒数']
        ],
        // 缺少证据由 handler 返回业务拒绝，保留旧调用可解析的 ok/code/status 结构。
        required: ['account', 'keyword', 'candidateName']
    ],
    handler: { Map args ->
        def normalize = { value -> value instanceof String ? value.replaceAll(/(?U)\s+/, ' ').trim() : '' }
        def account = args.account?.toString()?.trim()
        def keyword = args.keyword?.toString()?.trim()
        def candidateName = normalize(args.candidateName)
        def resumeId = normalize(args.resumeId)
        def jobName = normalize(args.jobName)
        def jobId = normalize(args.jobId)
        def validId = { value -> value instanceof String && value ==~ /[A-Za-z0-9_-]+/ }
        long timeout = (args.timeout == null ? 20 : args.timeout) as long
        if (!account || !keyword || !candidateName) throw new IllegalArgumentException('account、keyword、candidateName 不能为空')
        if (timeout < 1 || timeout > 60) throw new IllegalArgumentException('timeout 必须在 1～60 秒之间')
        boolean confirmed = args.confirmConsume == Boolean.TRUE
        def result = { int code, String status, Map details ->
            [code: code, ok: code == 200, status: status, candidateName: candidateName] + details
        }
        def refused = { int code, String status -> result(code, status, [consumeAttempted: false]) }
        if (!validId(resumeId)) return refused(409, 'CANDIDATE_EVIDENCE_REQUIRED')
        if (!jobName || !validId(jobId)) return refused(409, 'JOB_EVIDENCE_REQUIRED')

        def channel = 'https://ehire.51job.com'
        def searchUrl = channel + '/Revision/talent/search'
        def input = '#talent-search-vtop .talent_search_head .ai-search-input-wrapper input'
        def searchButton = '#talent-search-vtop .talent_search_head .ai-search-input-wrapper button'
        def item = '.virtual_list [role="group"] [role="listItem"]'
        // 只采信明确绑定到卡片/扣道具控件的属性。不能用搜索词、卡片的工作经历、全页文本推断招聘职位。
        // 虚拟列表会回收节点；验证和点击在同一次同步 DOM 执行中完成，不保存标记或按坐标再次点击。
        def inspect = '''
            const [url, input, keyword, item, name, resumeId, jobName, jobId, consume] = arguments;
            const norm = s => (s || '').replace(/\\s+/g, ' ').trim();
            const visible = el => el.getClientRects().length > 0 && getComputedStyle(el).visibility === 'visible';
            if (location.origin + location.pathname !== url || document.querySelector(input)?.value !== keyword)
                return 'SEARCH_INPUT_MISMATCH';
            const cards = [...document.querySelectorAll(item)].filter(visible);
            const matching = cards.filter(card => card.getAttribute('data-resume-id') === resumeId);
            if (matching.length > 1) return 'CANDIDATE_AMBIGUOUS';
            if (matching.length !== 1 || ![...matching[0].querySelectorAll('*')].some(el => visible(el) &&
                el.closest(item) === matching[0] && norm(el.innerText) === name &&
                ![...el.children].some(child => visible(child) && norm(child.innerText) === name)))
                return 'CANDIDATE_NOT_VERIFIED';
            const actions = [...matching[0].querySelectorAll('button, a, [role="button"]')].filter(el =>
                visible(el) && el.closest(item) === matching[0] && /^立即hi聊$/i.test(norm(el.innerText).replace(/\\s/g, '')));
            if (actions.length !== 1) return 'HI_CHAT_UNAVAILABLE';
            const button = actions[0];
            if (button.getAttribute('data-job-id') !== jobId || norm(button.getAttribute('data-job-name')) !== jobName)
                return 'JOB_NOT_VERIFIED';
            if (!(button instanceof HTMLElement) || button.closest(':disabled, [aria-disabled="true"], .is-disabled, .disabled, [inert]') ||
                getComputedStyle(button).pointerEvents === 'none') return 'HI_CHAT_UNAVAILABLE';
            if (!consume) return 'READY';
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
        def sameName = { row -> normalize(row.username) == candidateName }
        def readMessageTime = { message ->
            // 列表可能只包含已渲染的会话。仅凭新出现的会话ID无法排除未加载的旧会话，
            // 因此还要求首条发出消息自带可比较的绝对时间；不使用列表预览/会话时间或模糊的本地时间。
            try {
                return OffsetDateTime.parse(normalize(message.time)).toInstant()
            } catch (DateTimeParseException ignored) {
                return null
            }
        }

        if (confirmed && !ACTIVE_ACCOUNTS.add(account)) return refused(409, 'CHAT_START_IN_PROGRESS')
        boolean attempted = false
        String conversationId = null
        Instant clickStarted = null
        def unknown = { -> result(504, 'SUBMISSION_UNKNOWN', [consumeAttempted: true, conversationId: conversationId,
            hint: '可能已扣除道具。请先核对人才沟通列表及道具余额，不要自动重试。']) }
        try {
            def beforeIds = [] as Set
            if (confirmed) {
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
                def existing = before.findAll(sameName)
                if (existing) return result(409, 'EXISTING_CONVERSATION', [consumeAttempted: false,
                    conversationIds: existing.collect { it.conversationId }])
                beforeIds = before.collect { it.conversationId }.toSet()
            }

            def searchResult = browserManage.with(account, channel) { op ->
                op.open(searchUrl)
                if (op.currentUrl().split('[?#]', 2)[0].endsWith('/Revision/login'))
                    return refused(401, 'LOGIN_REQUIRED')
                if (!op.waitElement(input, timeout)) return refused(409, 'SEARCH_INPUT_NOT_FOUND')
                op.input(input, keyword, timeout)
                if (op.executeScript('return document.querySelector(arguments[0])?.value;', input) != keyword)
                    return refused(409, 'SEARCH_INPUT_MISMATCH')
                op.click(searchButton, timeout)
                if (!op.waitNetworkIdle(timeout) || !op.waitUntil({
                    op.executeScript('return [...document.querySelectorAll(arguments[0])].some(el => el.getClientRects().length > 0);',
                        item + ', .list-box .empty') == Boolean.TRUE
                }, timeout)) return refused(504, 'SEARCH_NOT_READY')

                def inspectTarget = { boolean consume ->
                    op.executeScript(inspect, searchUrl, input, keyword, item, candidateName, resumeId, jobName, jobId, consume)
                }
                def rejections = ['SEARCH_INPUT_MISMATCH', 'CANDIDATE_NOT_VERIFIED', 'CANDIDATE_AMBIGUOUS',
                    'JOB_NOT_VERIFIED', 'HI_CHAT_UNAVAILABLE']
                def state = inspectTarget(false)
                if (state != 'READY') return refused(409, state in rejections ? state : 'TARGET_NOT_VERIFIED')
                if (!confirmed) return result(200, 'READY', [consumeAttempted: false, resumeId: resumeId, jobId: jobId, jobName: jobName])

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
            def matches = after.findAll(sameName)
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
            return result(200, 'CHAT_CONFIRMED', [consumeAttempted: true, conversationId: conversationId,
                resumeId: resumeId, jobId: jobId, jobName: jobName, message: message])
        } catch (CancellationException | InterruptedException e) {
            throw e
        } catch (Exception e) {
            if (!attempted) throw e
            log.warn('立即Hi聊提交后未能核实结果，异常类型={}', e.class.simpleName)
            return unknown()
        } finally {
            if (confirmed) ACTIVE_ACCOUNTS.remove(account)
        }
    }
]
