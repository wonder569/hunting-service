import java.util.concurrent.CancellationException

return [
    name: 'qcwy_chat_start',
    description: '前程无忧-人才搜索后对指定候选人点击立即Hi聊，消耗聊天道具并回读首次发送记录。默认只预检，不扣道具。',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号（手机号）'],
            keyword: [type: 'string', description: '人才搜索条件'],
            candidateName: [type: 'string', description: '搜索卡片和聊天列表中的候选人姓名，精确匹配'],
            jobName: [type: 'string', description: '可选：人才沟通列表中的职位名称，用来核对会话'],
            confirmConsume: [type: 'boolean', default: false, description: '明确授权消耗聊天道具；仅 true 才点击立即Hi聊'],
            timeout: [type: 'integer', minimum: 1, maximum: 60, default: 20, description: '单步等待超时秒数']
        ],
        required: ['account', 'keyword', 'candidateName']
    ],
    handler: { Map args ->
        def normalize = { value -> (value ?: '').toString().replaceAll(/\s+/, ' ').trim() }
        def account = args.account?.toString()?.trim()
        def keyword = args.keyword?.toString()?.trim()
        def candidateName = normalize(args.candidateName)
        def jobName = normalize(args.jobName)
        long timeout = (args.timeout == null ? 20 : args.timeout) as long
        if (!account || !keyword || !candidateName) throw new IllegalArgumentException('account、keyword、candidateName 不能为空')
        if (timeout < 1 || timeout > 60) throw new IllegalArgumentException('timeout 必须在 1～60 秒之间')
        boolean confirmed = args.confirmConsume == Boolean.TRUE
        def channel = 'https://ehire.51job.com'
        def searchUrl = channel + '/Revision/talent/search'
        def input = '#talent-search-vtop .talent_search_head .ai-search-input-wrapper input'
        def searchButton = '#talent-search-vtop .talent_search_head .ai-search-input-wrapper button'
        def item = '.virtual_list [role="group"] [role="listItem"]'
        def mark = 'data-hunting-hi-chat'
        def target = "[${mark}]".toString()
        def result = { int code, String status, Map details ->
            [code: code, ok: code == 200, status: status, candidateName: candidateName] + details
        }
        def scan = '''
            const [item, name, mark, arm] = arguments;
            const norm = s => (s || '').replace(/\\s+/g, ' ').trim();
            const visible = el => el.getClientRects().length > 0 && getComputedStyle(el).visibility === 'visible';
            document.querySelectorAll('[' + mark + ']').forEach(el => el.removeAttribute(mark));
            const matches = [...document.querySelectorAll(item)].filter(card => visible(card) &&
                [...card.querySelectorAll('*')].some(el => visible(el) &&
                    norm(el.innerText) === name && ![...el.children].some(child => norm(child.innerText) === name)));
            if (matches.length !== 1) return { candidates: matches.length };
            const actions = [...matches[0].querySelectorAll('*')].filter(el => visible(el) &&
                /^立即hi聊$/i.test(norm(el.innerText).replace(/\\s/g, '')) &&
                ![...el.children].some(child => /^立即hi聊$/i.test(norm(child.innerText).replace(/\\s/g, ''))));
            const buttons = [...new Set(actions.map(el => {
                const control = el.closest('button, a, [role="button"]');
                return control && matches[0].contains(control) ? control : el;
            }))];
            if (buttons.length !== 1) return { candidates: 1, actions: buttons.length };
            const button = buttons[0];
            const disabled = !!button.closest(':disabled, [aria-disabled="true"], .is-disabled, .disabled') ||
                getComputedStyle(button).pointerEvents === 'none';
            if (arm && !disabled) button.setAttribute(mark, '');
            return { candidates: 1, actions: 1, disabled };
        '''
        def call = { String name, Map extra ->
            def payload = tools.call(name, [account: account, channel: channel, timeout: timeout] + extra)
            payload instanceof Map && payload.ok == true ? payload : null
        }
        def chatMatches = { snapshot -> snapshot.conversations.findAll { normalize(it.username) == candidateName } }
        if (confirmed) {
            def snapshot = call('qcwy_chat_list', [scope: 'all', limit: 200])
            if (snapshot == null || snapshot.truncated == true) {
                return result(409, 'CHAT_BASELINE_UNAVAILABLE', [consumeAttempted: false])
            }
            def before = chatMatches(snapshot)
            if (before) return result(409, 'EXISTING_CONVERSATION', [consumeAttempted: false,
                conversationIds: before.collect { it.conversationId }.findAll { it }])
        }

        boolean attempted = false
        String conversationId = null
        def unknown = { -> result(504, 'SUBMISSION_UNKNOWN', [consumeAttempted: true, conversationId: conversationId,
            hint: '可能已扣除道具。请先核对人才沟通列表及道具余额，不要自动重试。']) }
        try {
            def searchResult = browserManage.with(account, channel) { op ->
                op.open(searchUrl)
                def login = { -> op.currentUrl().split('[?#]', 2)[0].endsWith('/Revision/login') }
                if (login()) return result(401, 'LOGIN_REQUIRED', [consumeAttempted: false])
                if (!op.waitElement(input, timeout)) return result(409, 'SEARCH_INPUT_NOT_FOUND', [consumeAttempted: false])
                op.input(input, keyword, timeout)
                if (op.executeScript('return document.querySelector(arguments[0])?.value;', input) != keyword) {
                    return result(409, 'SEARCH_INPUT_MISMATCH', [consumeAttempted: false])
                }
                op.click(searchButton, timeout)
                if (!op.waitNetworkIdle(timeout) || !op.waitUntil({
                    op.executeScript('return [...document.querySelectorAll(arguments[0])].some(el => el.getClientRects().length > 0);',
                        item + ', .list-box .empty') == Boolean.TRUE
                }, timeout)) return result(504, 'SEARCH_NOT_READY', [consumeAttempted: false])

                try {
                    def state = op.executeScript(scan, item, candidateName, mark, confirmed)
                    if (state.candidates != 1) return result(state.candidates == 0 ? 404 : 409,
                        state.candidates == 0 ? 'CANDIDATE_NOT_FOUND' : 'CANDIDATE_AMBIGUOUS', [consumeAttempted: false])
                    if (state.actions != 1 || state.disabled) {
                        return result(409, 'HI_CHAT_UNAVAILABLE', [consumeAttempted: false])
                    }
                    if (!confirmed) return result(200, 'READY', [consumeAttempted: false])
                    attempted = true
                    op.click(target, timeout)
                    return null
                } finally {
                    if (confirmed && !attempted) {
                        op.executeScript('document.querySelectorAll(arguments[0]).forEach(el => el.removeAttribute(arguments[1]));', target, mark)
                    }
                }
            }
            if (searchResult != null) return searchResult

            // 工具组合必须在浏览器操作锁之外；此处只回读，不重发也不再次点击。
            def snapshot = call('qcwy_chat_list', [scope: 'all', limit: 200])
            if (snapshot == null || snapshot.truncated == true) return unknown()
            def candidates = chatMatches(snapshot)
            if (candidates.size() != 1 || (jobName && normalize(candidates[0].jobName) != jobName)) return unknown()
            conversationId = candidates[0].conversationId
            if (!conversationId) return unknown()
            def chat = call('qcwy_chat_read', [conversationId: conversationId, maxMessages: 10])
            if (chat?.panelMatched != true || normalize(chat.username) != candidateName || normalize(chat.chatWith) == '' ||
                    !(chat.lastHuman instanceof Map) || chat.lastHuman.from != 'mine' || !chat.lastHuman.msgId) return unknown()
            return result(200, 'CHAT_CONFIRMED', [consumeAttempted: true, conversationId: conversationId,
                jobName: candidates[0].jobName, message: chat.lastHuman])
        } catch (CancellationException | InterruptedException e) {
            throw e
        } catch (Exception e) {
            if (!attempted) throw e
            log.warn('立即Hi聊提交后未能核实结果，异常类型={}', e.class.simpleName)
            return unknown()
        }
    }
]
