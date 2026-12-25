return [
    name: 'qcwy_chat_read',
    description: '前程无忧-聊天巡检读取：按 data-conversation-id 打开指定会话，等右侧渲染稳定后返回最近消息与最后一条归属（other/mine/system），每条消息带稳定 msgId',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号（手机号）'],
            conversationId: [type: 'string', description: '会话ID，取自 qcwy_chat_list 的 data-conversation-id'],
            channel: [type: 'string', description: '渠道首页地址，默认 https://ehire.51job.com'],
            maxMessages: [type: 'integer', description: '最多返回最近多少条消息，默认 100'],
            timeout: [type: 'integer', description: '单步等待超时秒数，默认 20']
        ],
        required: ['account', 'conversationId']
    ],
    handler: { Map args ->
        def account = args?.account
        def conversationId = args?.conversationId?.toString()?.trim()
        def channel = args?.channel ?: 'https://ehire.51job.com'
        def maxMessages = (args?.maxMessages ?: 100) as int
        def timeout = (args?.timeout ?: 20) as long
        if (!account) throw new IllegalArgumentException('account 不能为空')
        if (!conversationId) throw new IllegalArgumentException('conversationId 不能为空')
        if (!(conversationId ==~ /[A-Za-z0-9_-]+/)) {
            throw new IllegalArgumentException("conversationId 含非法字符: ${conversationId}")
        }
        if (maxMessages < 1) maxMessages = 1

        def CHAT_URL = 'https://ehire.51job.com/Revision/chat'
        def TALENT_MENU = '#sensor_talentcommunicate'
        def ALL_MENU = '#im-sdk-container .menu-item-all.menu-item'
        def TAB_ALL = '#im_header_page_nav #sensor_Bchat_filterAll'
        def TAB_GREETING = '#im_header_page_nav #sensor_Bchat_newgreeting'
        def LIST_BOX = '.im-chat-content .conversation-list'
        def LIST_ITEM_SEL = '.conversation-list .list-item'
        def ITEM_SEL = "${LIST_ITEM_SEL}[data-conversation-id='${conversationId}']".toString()

        // 左侧“全部职位”菜单用 menu-item_active；顶部筛选页签（全部/新招呼）用 active
        def MENU_ACTIVE_JS = '''
            var el = document.querySelector(arguments[0]);
            return !!(el && el.classList && el.classList.contains('menu-item_active'));
        '''
        def TAB_ACTIVE_JS = '''
            var el = document.querySelector(arguments[0]);
            return !!(el && el.classList && el.classList.contains('active'));
        '''
        def SELECTED_JS = '''
            var el = document.querySelector(arguments[0]);
            return !!(el && el.classList && el.classList.contains('selected'));
        '''
        def COUNT_JS = 'return document.querySelectorAll(arguments[0]).length;'
        def USERNAME_JS = '''
            var el = document.querySelector(arguments[0]);
            var n = el ? el.querySelector('span.username') : null;
            return n ? ((n.textContent || '').trim()) : '';
        '''
        // 右侧消息区签名：条数 + 首尾 msgId。会话切换后必然变化，用它判定“右侧已换成目标会话”
        def SIG_JS = '''
            var list = document.querySelectorAll('#IMMessageList > .im-message-item');
            var n = list.length;
            return {
              count: n,
              firstId: n ? (list[0].id || '') : '',
              lastId: n ? (list[n - 1].id || '') : ''
            };
        '''
        // 当前所在会话名（占位符“发送给 XXX”与列表用户名交叉校验，防止面板与目标不一致）
        def CHAT_WITH_JS = '''
            var el = document.querySelector('#drop-area');
            return el ? (el.getAttribute('placeholder') || '') : '';
        '''
        // 消息解析：
        //   .im-message-item 的 id 即稳定 msgId
        //   一个 item 可能同时含时间行（.message-item.im-message-time）与气泡（.message-item.others/.mine）
        //   AI 人才报告卡片（.ai-report-card）无 others/mine，归为 from=system、type=aiReport
        def MSG_JS = '''
            var list = document.querySelectorAll('#IMMessageList > .im-message-item');
            var limit = arguments[0] || 100;
            var all = [];
            for (var i = 0; i < list.length; i++) {
              var item = list[i];
              var rec = {
                msgId: item.id || '',
                time: '',
                from: '',
                type: 'unknown',
                text: '',
                title: '',
                tags: []
              };
              var timeEl = item.querySelector(':scope > .message-item.im-message-time .im-tip-text');
              if (timeEl) rec.time = (timeEl.textContent || '').trim();

              var bubble = item.querySelector(':scope > .message-item.others, :scope > .message-item.mine');
              if (bubble) {
                rec.from = bubble.classList.contains('others') ? 'other' : 'mine';
                var box = bubble.querySelector('span.text-box');
                if (box) {
                  rec.text = (box.textContent || '').trim();
                  rec.type = 'text';
                } else {
                  var ref = bubble.querySelector('.chat-popover-reference') || bubble;
                  rec.text = (ref.innerText || '').replace(/\\s+/g, ' ').trim();
                  rec.type = 'rich';
                }
                all.push(rec);
                continue;
              }
              var card = item.querySelector(':scope > .ai-report-card');
              if (card) {
                var t = card.querySelector('.header-title');
                rec.type = 'aiReport';
                rec.from = 'system';
                rec.title = t ? (t.textContent || '').trim() : '';
                var sum = card.querySelector('.ai-report-summary');
                rec.text = sum ? (sum.textContent || '').trim() : '';
                var tags = card.querySelectorAll('.ai-report-tag');
                for (var k = 0; k < tags.length; k++) {
                  rec.tags.push((tags[k].textContent || '').trim());
                }
                all.push(rec);
                continue;
              }
              if (timeEl) {
                rec.type = 'time';
                all.push(rec);
                continue;
              }
              rec.type = 'other';
              rec.from = 'system';
              rec.text = (item.innerText || '').replace(/\\s+/g, ' ').trim();
              all.push(rec);
            }
            var tail = all.length > limit ? all.slice(all.length - limit) : all;
            return {total: all.length, messages: tail};
        '''

        return browserManage.with(account, channel) { op ->
            def isMenuActive = { String sel -> op.executeScript(MENU_ACTIVE_JS, sel) == Boolean.TRUE }
            def isTabActive = { String sel -> op.executeScript(TAB_ACTIVE_JS, sel) == Boolean.TRUE }
            def itemCount = { String sel -> ((op.executeScript(COUNT_JS, sel) ?: 0) as int) }
            def sigOf = { -> op.executeScript(SIG_JS) }
            def switchTab = { String tab, long waitSec ->
                if (isTabActive(tab)) return true
                op.click(tab, waitSec)
                if (!op.waitUntil({ isTabActive(tab) }, 8)) return false
                op.randomWait(300, 700)
                try { op.waitNetworkIdle(Math.min(waitSec, 6L)) } catch (Exception ignored) { }
                op.randomWait(200, 500)
                return true
            }

            // 1. 幂等进入聊天页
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
                return [code: 401, ok: false, needLogin: true, conversationId: conversationId,
                        reason: '未能进入聊天页: ' + op.currentUrl()]
            }
            if (!op.waitElement('#im-sdk-container', timeout)) {
                return [code: 409, ok: false, needLogin: false, conversationId: conversationId,
                        reason: '聊天容器未加载: ' + op.currentUrl()]
            }
            if (op.isVisible(ALL_MENU) && !isMenuActive(ALL_MENU)) {
                op.click(ALL_MENU, timeout)
                op.waitUntil({ isMenuActive(ALL_MENU) }, 8)
            }
            if (!op.waitElement(LIST_BOX, timeout)) {
                return [code: 409, ok: false, needLogin: false, conversationId: conversationId,
                        reason: '会话列表容器未加载: ' + op.currentUrl()]
            }

            // 2. 固定切到“全部”页签：只有该页签的 list-item 带 data-conversation-id
            if (!switchTab(TAB_ALL, timeout)) {
                return [code: 409, ok: false, conversationId: conversationId,
                        reason: '筛选页签未激活: ' + TAB_ALL]
            }
            op.waitUntil({ itemCount(LIST_ITEM_SEL) > 0 }, Math.min(timeout, 8L))
            if (itemCount(ITEM_SEL) == 0) {
                return [code: 404, ok: false, conversationId: conversationId,
                        reason: '当前列表未找到该会话（可能需要滚动加载或已被归档）']
            }

            // 3. 点开会话；已选中则直接复用当前面板
            def wasSelected = op.executeScript(SELECTED_JS, ITEM_SEL) == Boolean.TRUE
            def before = sigOf()
            def beforeCount = (before instanceof Map) ? ((before.count ?: 0) as int) : 0
            if (!wasSelected) {
                op.click(ITEM_SEL, timeout)
                if (!op.waitUntil({ op.executeScript(SELECTED_JS, ITEM_SEL) == Boolean.TRUE }, 10)) {
                    return [code: 409, ok: false, conversationId: conversationId,
                            reason: '点击后会话未进入 selected 状态']
                }
                if (beforeCount > 0) {
                    // 右侧数据仍在渲染：签名必须变化，否则拿到的是上一个会话的旧消息
                    def changed = op.waitUntil({
                        def sig = sigOf()
                        sig instanceof Map && before instanceof Map &&
                                (sig.count != before.count || sig.firstId != before.firstId || sig.lastId != before.lastId)
                    }, Math.min(timeout, 10L))
                    if (!changed) {
                        def sigNow = sigOf()
                        if (sigNow instanceof Map && ((sigNow.count ?: 0) as int) > 0) {
                            return [code: 409, ok: false, stale: true, conversationId: conversationId,
                                    reason: '右侧消息未刷新，仍是上一个会话内容，请重试']
                        }
                    }
                } else {
                    // 点击前右侧无消息：等目标会话渲染出消息；目标本身为空会话则短超时后按空处理
                    op.waitUntil({
                        def sig = sigOf()
                        sig instanceof Map && ((sig.count ?: 0) as int) > 0
                    }, Math.min(timeout, 6L))
                    op.randomWait(400, 800)
                }
            }

            // 4. 等渲染稳定（连续两次签名一致）+ 网络空闲尽力而为
            def prevSig = null
            op.waitUntil({
                def sig = sigOf()
                def same = prevSig != null && sig == prevSig
                prevSig = sig
                same
            }, Math.min(timeout, 8L))
            try { op.waitNetworkIdle(Math.min(timeout, 6L)) } catch (Exception ignored) { }

            // 5. 解析消息
            def raw = op.executeScript(MSG_JS, maxMessages)
            def messages = (raw instanceof Map && raw.messages instanceof List) ? raw.messages : []
            def total = raw instanceof Map ? ((raw.total ?: 0) as int) : 0

            def last = null
            def lastHuman = null
            def lastTime = null
            messages.each { m ->
                if (!(m instanceof Map)) return
                if (m.type == 'time') {
                    if (m.time) lastTime = m.time
                    return
                }
                if (m.time) lastTime = m.time
                last = m
                if (m.from == 'other' || m.from == 'mine') lastHuman = m
            }

            def username = op.executeScript(USERNAME_JS, ITEM_SEL)
            def chatWith = op.executeScript(CHAT_WITH_JS)
            def panelMatched = true
            if (username && chatWith) {
                panelMatched = chatWith.contains(username.toString())
            }

            return [
                code: 200,
                ok: true,
                conversationId: conversationId,
                username: username ?: '',
                chatWith: chatWith ?: '',
                panelMatched: panelMatched,
                total: total,
                returned: messages.size(),
                truncated: total > messages.size(),
                messages: messages,
                lastMsgId: last ? (last.msgId ?: '') : '',
                lastFrom: last ? (last.from ?: '') : '',
                lastType: last ? (last.type ?: '') : '',
                lastText: last ? (last.text ?: '') : '',
                lastTime: lastTime ?: '',
                last: last,
                lastHuman: lastHuman
            ]
        }
    }
]
