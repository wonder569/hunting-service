return [
    name: 'qcwy_chat_send',
    description: '前程无忧-聊天巡检发送：打开指定会话，校验 expectedLastMsgId 后输入并发送一条文本，回读确认已落地（末条为 mine 且文本一致），返回新 msgId',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号（手机号）'],
            conversationId: [type: 'string', description: '会话ID，取自 qcwy_chat_list 的 data-conversation-id'],
            text: [type: 'string', description: '发送文本，单行，最长 300 字（逐字键入约 0.25~0.35s/字）'],
            expectedLastMsgId: [type: 'string', description: '读取时最后一条消息的 msgId（CAS 校验）；末条为 mine 时必填，防止重复发送'],
            channel: [type: 'string', description: '渠道首页地址，默认 https://ehire.51job.com'],
            timeout: [type: 'integer', description: '单步等待超时秒数，默认 30']
        ],
        required: ['account', 'conversationId', 'text']
    ],
    handler: { Map args ->
        def account = args?.account
        def conversationId = args?.conversationId?.toString()?.trim()
        def text = args?.text?.toString()
        def expectedLastMsgId = args?.expectedLastMsgId?.toString()?.trim()
        def channel = args?.channel ?: 'https://ehire.51job.com'
        def timeout = (args?.timeout ?: 30) as long
        if (!account) throw new IllegalArgumentException('account 不能为空')
        if (!conversationId) throw new IllegalArgumentException('conversationId 不能为空')
        if (!(conversationId ==~ /[A-Za-z0-9_-]+/)) {
            throw new IllegalArgumentException("conversationId 含非法字符: ${conversationId}")
        }
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException('text 不能为空')
        // 输入逐字敲键盘，换行可能触发发送；统一折叠成单行
        def body = text.replaceAll('\\s+', ' ').trim()
        if (body.length() > 300) throw new IllegalArgumentException("text 过长（>300）: ${body.length()}")

        def CHAT_URL = 'https://ehire.51job.com/Revision/chat'
        def TALENT_MENU = '#sensor_talentcommunicate'
        def ALL_MENU = '#im-sdk-container .menu-item-all.menu-item'
        def TAB_ALL = '#im_header_page_nav #sensor_Bchat_filterAll'
        def LIST_BOX = '.im-chat-content .conversation-list'
        def LIST_ITEM_SEL = '.conversation-list .list-item'
        def ITEM_SEL = "${LIST_ITEM_SEL}[data-conversation-id='${conversationId}']".toString()
        def AREA_SEL = '#drop-area'
        def SEND_BTN = '.send-box button.new-send-button'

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
        def SIG_JS = '''
            var list = document.querySelectorAll('#IMMessageList > .im-message-item');
            var n = list.length;
            return {
              count: n,
              firstId: n ? (list[0].id || '') : '',
              lastId: n ? (list[n - 1].id || '') : ''
            };
        '''
        // 只取最后一条有效消息（跳过时间分隔行），用于 CAS 校验与发送确认
        def LAST_JS = '''
            var list = document.querySelectorAll('#IMMessageList > .im-message-item');
            var last = null;
            for (var i = 0; i < list.length; i++) {
              var item = list[i];
              var bubble = item.querySelector(':scope > .message-item.others, :scope > .message-item.mine');
              if (bubble) {
                var box = bubble.querySelector('span.text-box');
                var ref = bubble.querySelector('.chat-popover-reference') || bubble;
                last = {
                  msgId: item.id || '',
                  from: bubble.classList.contains('others') ? 'other' : 'mine',
                  type: box ? 'text' : 'rich',
                  text: box ? ((box.textContent || '').trim()) : ((ref.innerText || '').replace(/\\s+/g, ' ').trim())
                };
                continue;
              }
              var card = item.querySelector(':scope > .ai-report-card');
              if (card) {
                var title = card.querySelector('.header-title');
                last = {
                  msgId: item.id || '',
                  from: 'system',
                  type: 'aiReport',
                  text: title ? ((title.textContent || '').trim()) : ''
                };
                continue;
              }
              if (item.querySelector(':scope > .message-item.im-message-time')) continue;
              last = {
                msgId: item.id || '',
                from: 'system',
                type: 'other',
                text: (item.innerText || '').replace(/\\s+/g, ' ').trim()
              };
            }
            return {count: list.length, last: last};
        '''
        // 输入区当前文本 + 占位符（占位符“发送给 XXX”用于确认右侧面板属于目标会话）
        def AREA_JS = '''
            var el = document.querySelector(arguments[0]);
            if (!el) return {exists: false, text: '', placeholder: ''};
            return {
              exists: true,
              text: (el.innerText || '').replace(/\\s+/g, ' ').trim(),
              placeholder: el.getAttribute('placeholder') || ''
            };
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
                return [code: 401, ok: false, sent: false, needLogin: true,
                        conversationId: conversationId, reason: '未能进入聊天页: ' + op.currentUrl()]
            }
            if (!op.waitElement('#im-sdk-container', timeout)) {
                return [code: 409, ok: false, sent: false,
                        conversationId: conversationId, reason: '聊天容器未加载: ' + op.currentUrl()]
            }
            if (op.isVisible(ALL_MENU) && !isMenuActive(ALL_MENU)) {
                op.click(ALL_MENU, timeout)
                op.waitUntil({ isMenuActive(ALL_MENU) }, 8)
            }
            if (!op.waitElement(LIST_BOX, timeout)) {
                return [code: 409, ok: false, sent: false,
                        conversationId: conversationId, reason: '会话列表容器未加载: ' + op.currentUrl()]
            }

            // 2. 固定切到“全部”页签：只有该页签的 list-item 带 data-conversation-id
            if (!switchTab(TAB_ALL, timeout)) {
                return [code: 409, ok: false, sent: false, conversationId: conversationId,
                        reason: '筛选页签未激活: ' + TAB_ALL]
            }
            op.waitUntil({ itemCount(LIST_ITEM_SEL) > 0 }, Math.min(timeout, 8L))
            if (itemCount(ITEM_SEL) == 0) {
                return [code: 404, ok: false, sent: false, conversationId: conversationId,
                        reason: '当前列表未找到该会话']
            }

            // 3. 点开会话并等右侧换成目标会话，否则拒绝发送（避免发到上一个会话）
            def wasSelected = op.executeScript(SELECTED_JS, ITEM_SEL) == Boolean.TRUE
            def before = sigOf()
            def beforeCount = (before instanceof Map) ? ((before.count ?: 0) as int) : 0
            if (!wasSelected) {
                op.click(ITEM_SEL, timeout)
                if (!op.waitUntil({ op.executeScript(SELECTED_JS, ITEM_SEL) == Boolean.TRUE }, 10)) {
                    return [code: 409, ok: false, sent: false, conversationId: conversationId,
                            reason: '点击后会话未进入 selected 状态']
                }
                if (beforeCount > 0) {
                    def changed = op.waitUntil({
                        def sig = sigOf()
                        sig instanceof Map && before instanceof Map &&
                                (sig.count != before.count || sig.firstId != before.firstId || sig.lastId != before.lastId)
                    }, Math.min(timeout, 10L))
                    if (!changed) {
                        def sigNow = sigOf()
                        if (sigNow instanceof Map && ((sigNow.count ?: 0) as int) > 0) {
                            return [code: 409, ok: false, sent: false, stale: true, conversationId: conversationId,
                                    reason: '右侧消息仍为上一个会话内容，拒绝发送，请重试']
                        }
                    }
                } else {
                    op.waitUntil({
                        def sig = sigOf()
                        sig instanceof Map && ((sig.count ?: 0) as int) > 0
                    }, Math.min(timeout, 6L))
                    op.randomWait(400, 800)
                }
            }
            def prevSig = null
            op.waitUntil({
                def sig = sigOf()
                def same = prevSig != null && sig == prevSig
                prevSig = sig
                same
            }, Math.min(timeout, 8L))
            try { op.waitNetworkIdle(Math.min(timeout, 6L)) } catch (Exception ignored) { }

            // 4. 面板归属校验：占位符“发送给 XXX”需包含目标会话用户名
            if (!op.waitElement(AREA_SEL, timeout)) {
                return [code: 409, ok: false, sent: false, conversationId: conversationId,
                        reason: '输入区未就绪: ' + op.currentUrl()]
            }
            def username = op.executeScript(USERNAME_JS, ITEM_SEL)
            def area = op.executeScript(AREA_JS, AREA_SEL)
            if (!(area instanceof Map) || !area.exists) {
                return [code: 409, ok: false, sent: false, conversationId: conversationId,
                        reason: '输入区不可用（可能未登录或被风控）: ' + op.currentUrl()]
            }
            if (username && area.placeholder && !area.placeholder.toString().contains(username.toString())) {
                return [code: 409, ok: false, sent: false, conversationId: conversationId,
                        username: username, placeholder: area.placeholder,
                        reason: '面板归属不一致：占位符与目标会话用户名不匹配']
            }

            // 5. CAS：最后一条消息与调用方期望不一致则不发
            def beforeState = op.executeScript(LAST_JS)
            def last = beforeState instanceof Map ? beforeState.last : null
            def actualLastId = (last instanceof Map) ? ((last.msgId ?: '') as String) : ''
            if (expectedLastMsgId) {
                if (actualLastId != expectedLastMsgId) {
                    return [code: 409, ok: false, sent: false, reason: 'LAST_MESSAGE_CHANGED',
                            conversationId: conversationId, expectedLastMsgId: expectedLastMsgId,
                            actualLastMsgId: actualLastId, last: last]
                }
            } else if (last instanceof Map && last.from == 'mine') {
                return [code: 409, ok: false, sent: false, reason: 'NEED_EXPECTED_LAST_MSG_ID',
                        conversationId: conversationId, last: last,
                        hint: '末条为自己发送，必须带 expectedLastMsgId 才允许再次发送']
            }
            def countBeforeSend = beforeState instanceof Map ? ((beforeState.count ?: 0) as int) : 0

            // 6. 输入（contenteditable，逐字键入触发 Vue 绑定），并回读校验
            if (area.text) {
                // 清掉残留草稿：传空串会聚焦并全选后 Backspace
                op.input(AREA_SEL, '', timeout)
            }
            op.input(AREA_SEL, body, timeout)
            op.randomWait(200, 500)
            def typed = op.executeScript(AREA_JS, AREA_SEL)
            def typedText = typed instanceof Map ? (typed.text ?: '').toString() : ''
            if (typedText != body) {
                return [code: 409, ok: false, sent: false, reason: 'TYPING_MISMATCH',
                        conversationId: conversationId, expectedText: body, typedText: typedText]
            }

            // 7. 点击发送并等新消息落地：末条 mine 且文本一致且 msgId 变化
            op.click(SEND_BTN, timeout)
            def norm = { Object s -> (s == null ? '' : s.toString()).replaceAll('\\s+', ' ').trim() }
            def confirmed = op.waitUntil({
                def now = op.executeScript(LAST_JS)
                if (!(now instanceof Map)) return false
                def l = now.last
                if (!(l instanceof Map)) return false
                if (l.from != 'mine') return false
                if (norm(l.text) != body) return false
                def newId = (l.msgId ?: '').toString()
                if (newId && newId != actualLastId) return true
                return !newId && ((now.count ?: 0) as int) > countBeforeSend
            }, Math.min(Math.max(timeout, 10L), 25L))

            def afterState = op.executeScript(LAST_JS)
            def afterLast = afterState instanceof Map ? afterState.last : null
            if (!confirmed) {
                return [code: 504, ok: false, sent: false, reason: 'SEND_NOT_CONFIRMED',
                        conversationId: conversationId, text: body, last: afterLast,
                        hint: '不确定是否已发出，重试前先调 qcwy_chat_read 核对']
            }
            return [
                code: 200,
                ok: true,
                sent: true,
                conversationId: conversationId,
                text: body,
                sentMsgId: (afterLast instanceof Map) ? (afterLast.msgId ?: '') : '',
                last: afterLast,
                count: afterState instanceof Map ? ((afterState.count ?: 0) as int) : 0
            ]
        }
    }
]
