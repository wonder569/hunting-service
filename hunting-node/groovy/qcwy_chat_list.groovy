return [
    name: 'qcwy_chat_list',
    description: '前程无忧-聊天巡检列表：进入聊天页，选筛选页签（all=全部聊天，项带 conversationId；greeting=新招呼，项本身无 id，自动回查 all 列表补齐 conversationId）',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号（手机号）'],
            channel: [type: 'string', description: '渠道首页地址，默认 https://ehire.51job.com'],
            scope: [type: 'string', enum: ['all', 'greeting'], description: '筛选页签：all=全部聊天，greeting=新招呼，默认 greeting'],
            limit: [type: 'integer', description: '最多返回条数，默认 50'],
            timeout: [type: 'integer', description: '单步等待超时秒数，默认 20']
        ],
        required: ['account']
    ],
    handler: { Map args ->
        def account = args?.account
        def channel = args?.channel ?: 'https://ehire.51job.com'
        def scope = (args?.scope ?: 'greeting').toString().toLowerCase()
        def limit = (args?.limit ?: 50) as int
        def timeout = (args?.timeout ?: 20) as long
        if (!account) throw new IllegalArgumentException('account 不能为空')
        if (!(scope in ['all', 'greeting'])) throw new IllegalArgumentException("scope 仅支持 all/greeting: ${scope}")
        if (limit < 1) limit = 1

        def CHAT_URL = 'https://ehire.51job.com/Revision/chat'
        def TALENT_MENU = '#sensor_talentcommunicate'
        def ALL_MENU = '#im-sdk-container .menu-item-all.menu-item'
        def TAB_ALL = '#im_header_page_nav #sensor_Bchat_filterAll'
        def TAB_GREETING = '#im_header_page_nav #sensor_Bchat_newgreeting'
        def LIST_ROOT = '.im-chat-content .conversation-list'

        // 左侧“全部职位”菜单用 menu-item_active；顶部筛选页签（全部/新招呼）用 active
        def MENU_ACTIVE_JS = '''
            var el = document.querySelector(arguments[0]);
            return !!(el && el.classList && el.classList.contains('menu-item_active'));
        '''
        def TAB_ACTIVE_JS = '''
            var el = document.querySelector(arguments[0]);
            return !!(el && el.classList && el.classList.contains('active'));
        '''
        def COUNT_JS = '''
            var roots = document.querySelectorAll('.im-chat-content .conversation-list');
            var n = 0;
            for (var i = 0; i < roots.length; i++) {
              var r = roots[i].getBoundingClientRect();
              if (r.width > 0 && r.height > 0) n += roots[i].querySelectorAll('.list-item').length;
            }
            return n;
        '''
        // 当前可见会话列表快照：统一按 .conversation-list .list-item 读取；all 页签的 item 带 data-conversation-id，新招呼页签不带
        def LIST_JS = '''
            var limit = arguments[0];
            var roots = document.querySelectorAll('.im-chat-content .conversation-list');
            var root = null;
            for (var i = 0; i < roots.length; i++) {
              var r = roots[i].getBoundingClientRect();
              if (r.width > 0 && r.height > 0) { root = roots[i]; break; }
            }
            if (!root && roots.length) root = roots[0];
            var items = root ? root.querySelectorAll('.list-item') : [];
            var out = [];
            for (var k = 0; k < items.length && out.length < limit; k++) {
              var el = items[k];
              var nameEl = el.querySelector('span.username');
              var jobEl = el.querySelector('span.jobname');
              var dateEl = el.querySelector('.message-date');
              var msgEl = el.querySelector('.last-message');
              var unreadEl = el.querySelector('.notify.checkUnread');
              var text = (el.innerText || '').replace(/\\s+/g, ' ').trim();
              var cid = el.getAttribute('data-conversation-id') || '';
              out.push({
                index: k,
                conversationId: cid,
                username: nameEl ? (nameEl.textContent || '').trim() : '',
                jobName: jobEl ? (jobEl.textContent || '').trim() : '',
                date: dateEl ? (dateEl.textContent || '').trim() : '',
                preview: msgEl ? (msgEl.innerText || '').replace(/\\s+/g, ' ').trim() : '',
                unread: !!(unreadEl && unreadEl.offsetParent !== null),
                selected: el.classList.contains('selected'),
                text: text,
                fingerprint: cid + '|' + text
              });
            }
            return {total: items.length, conversations: out};
        '''

        return browserManage.with(account, channel) { op ->
            def isMenuActive = { String sel -> op.executeScript(MENU_ACTIVE_JS, sel) == Boolean.TRUE }
            def isTabActive = { String sel -> op.executeScript(TAB_ACTIVE_JS, sel) == Boolean.TRUE }
            def itemCount = { -> ((op.executeScript(COUNT_JS) ?: 0) as int) }
            def switchTab = { String tab, long waitSec ->
                if (isTabActive(tab)) return true
                op.click(tab, waitSec)
                if (!op.waitUntil({ isTabActive(tab) }, 8)) return false
                op.randomWait(300, 700)
                try { op.waitNetworkIdle(Math.min(waitSec, 6L)) } catch (Exception ignored) { }
                op.randomWait(200, 500)
                return true
            }
            def snapshot = { int max ->
                def data = op.executeScript(LIST_JS, max)
                def total = data instanceof Map ? ((data.total ?: 0) as int) : 0
                def list = (data instanceof Map && data.conversations instanceof List) ? data.conversations : []
                return [total: total, list: list]
            }

            // 1. 幂等进入聊天页；未登录/被踢回登录页时返回 needLogin
            if (!op.currentUrl().contains('/Revision/chat')) {
                op.open(channel)
                if (op.isVisible(TALENT_MENU)) {
                    op.click(TALENT_MENU, timeout)
                }
                if (!op.waitUntil({ op.currentUrl().contains('/Revision/chat') }, 10)) {
                    op.open(CHAT_URL)
                }
            }
            if (!op.waitUntil({ op.currentUrl().contains('/Revision/chat') }, timeout)) {
                return [code: 401, ok: false, needLogin: true, scope: scope,
                        total: 0, returned: 0, truncated: false, conversations: [],
                        reason: '未能进入聊天页: ' + op.currentUrl()]
            }
            if (!op.waitElement('#im-sdk-container', timeout)) {
                return [code: 409, ok: false, needLogin: false, scope: scope,
                        total: 0, returned: 0, truncated: false, conversations: [],
                        reason: '聊天容器未加载: ' + op.currentUrl()]
            }

            // 2. “全部职位”工作区
            if (op.isVisible(ALL_MENU) && !isMenuActive(ALL_MENU)) {
                op.click(ALL_MENU, timeout)
                op.waitUntil({ isMenuActive(ALL_MENU) }, 8)
            }
            if (!op.waitElement(LIST_ROOT, timeout)) {
                return [code: 409, ok: false, needLogin: false, scope: scope,
                        total: 0, returned: 0, truncated: false, conversations: [],
                        reason: '会话列表容器未加载: ' + op.currentUrl()]
            }

            // 3. 选筛选页签
            def tab = scope == 'all' ? TAB_ALL : TAB_GREETING
            if (!switchTab(tab, timeout)) {
                return [code: 409, ok: false, needLogin: false, scope: scope,
                        total: 0, returned: 0, truncated: false, conversations: [],
                        reason: '筛选页签未激活: ' + tab]
            }
            op.waitUntil({ itemCount() > 0 }, Math.min(timeout, 8L))

            if (scope != 'greeting') {
                def snap = snapshot(limit)
                return [
                    code: 200,
                    ok: true,
                    scope: 'all',
                    total: snap.total,
                    returned: snap.list.size(),
                    truncated: snap.total > snap.list.size(),
                    conversations: snap.list
                ]
            }

            // 4. 新招呼页签的 list-item 没有 data-conversation-id：
            //    先抓新招呼列表，再切回全部列表按 username+jobName 反查 conversationId 补齐
            def greetSnap = snapshot(limit)
            def allSnap = [total: 0, list: []]
            if (greetSnap.list.any { !it.conversationId }) {
                if (switchTab(TAB_ALL, timeout)) {
                    op.waitUntil({ itemCount() > 0 }, Math.min(timeout, 8L))
                    allSnap = snapshot(Math.max(limit, 200))
                }
            }
            def idByKey = [:]
            def dupKeys = new HashSet()
            allSnap.list.each { item ->
                def key = (item.username ?: '') + '\u0001' + (item.jobName ?: '')
                if (idByKey.containsKey(key) && idByKey[key] != item.conversationId) {
                    dupKeys << key
                } else if (item.conversationId) {
                    idByKey[key] = item.conversationId
                }
            }
            def unmatched = 0
            def conversations = greetSnap.list.collect { item ->
                def copy = new LinkedHashMap(item)
                if (!copy.conversationId) {
                    def key = (copy.username ?: '') + '\u0001' + (copy.jobName ?: '')
                    if (dupKeys.contains(key)) {
                        unmatched++
                    } else if (idByKey.containsKey(key)) {
                        copy.conversationId = idByKey[key]
                        copy.fingerprint = copy.conversationId + '|' + (copy.text ?: '')
                    } else {
                        unmatched++
                    }
                }
                copy
            }
            return [
                code: 200,
                ok: true,
                scope: 'greeting',
                total: greetSnap.total,
                returned: conversations.size(),
                truncated: greetSnap.total > conversations.size(),
                unmatched: unmatched,
                conversations: conversations
            ]
        }
    }
]
