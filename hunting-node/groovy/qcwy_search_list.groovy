return [
    name: 'qcwy-search-list',
    title: '前程无忧-人才搜索-列表',
    description: '前程无忧-人才搜索-列表：按关键字搜索候选人，逐条打开详情并返回简历截图引用',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号（手机号）'],
            maxCount: [type: 'integer', minimum: 0, default: 10, description: '最多成功采集的候选人数'],
            keyword: [type: 'string', description: '搜索关键字'],
            channel: [type: 'string', description: '渠道首页地址'],
            timeout: [type: 'integer', minimum: 0, default: 20, description: '单步等待超时秒数'],
            workYear: [type: 'string', description: '工作年限均值'],
            gender: [type: 'string', description: '性别'],
            education: [type: 'string', description: '学历'],
            school: [type: 'string', description: '毕业学校类型'],
            industry: [type: 'string', description: '行业'],
            salary: [type: 'string', description: '薪资'],
            hasVisited: [type: 'string', description: '是否过滤已经浏览过的'],
            hasChatted: [type: 'string', description: '是否过滤已经沟通过的']
        ],
        required: ['account', 'keyword']
    ],
    handler: { Map args ->
        String account = args.account?.toString()?.trim()
        String keyword = args.keyword?.toString()?.trim()
        String channel = args.channel ?: 'https://ehire.51job.com'
        int maxCount = (args.maxCount == null ? 10 : args.maxCount) as int
        long timeout = (args.timeout == null ? 20 : args.timeout) as long

        if (!account || !keyword) throw new IllegalArgumentException('account 和 keyword 不能为空')
        if (maxCount < 0 || timeout < 0) throw new IllegalArgumentException('maxCount 和 timeout 不能小于 0')
        if (maxCount == 0) return []

        def navSelector = '.eh_side_nav_ul .eh_menu_item'
        def menuSelector = '#sensor_talentsearch_menu'
        def inputSelector = '.talent_search_head .ai-search-input-wrapper input'
        def buttonSelector = '.talent_search_head .ai-search-input-wrapper button'
        def itemSelector = ".talent-search-container .virtual_list [role='group'] [role='listItem']"
        def emptySelector = '.list-box .empty'
        def detailSelector = '.resume_detail_left .left_item.resume_main_wrap'
        def pickAttribute = 'data-hunting-search-pick'
        def pickSelector = "[${pickAttribute}] .info_content .userinfo".toString()

        def windowJs = '''
            const [itemSelector, pickAttribute, targetKey] = arguments;
            const normalize = value => (value || '').replace(/\\s+/g, ' ').trim();
            const entries = Array.from(document.querySelectorAll(itemSelector)).flatMap(card => {
                const info = card.querySelector('.info_content .userinfo');
                const name = normalize(info?.querySelector('.name')?.textContent);
                if (!name || !card.getClientRects().length) return [];

                const explicit = normalize(card.getAttribute('data-resume-id'));
                const markers = [...card.querySelectorAll('.no_interested_div[id^="no_interested_"]')];
                const suffix = markers.length === 1 ? /^no_interested_([0-9]+)$/.exec(markers[0].id)?.[1] : null;
                if (markers.length && (!suffix || (explicit && explicit !== suffix))) return [];
                const resumeId = explicit || suffix;
                const signature = normalize(card.querySelector('.info_content')?.innerText);
                const key = resumeId ? 'rid:' + resumeId
                    : signature && signature !== name ? 'text:' + signature : null;
                return key ? [{card, row: {name, resumeId: resumeId || null, key}}] : [];
            });
            if (targetKey == null) return entries.map(entry => entry.row);

            document.querySelectorAll('[' + pickAttribute + ']').forEach(card => card.removeAttribute(pickAttribute));
            const matches = entries.filter(entry => entry.row.key === targetKey);
            if (matches.length !== 1) return false;
            matches[0].card.setAttribute(pickAttribute, '1');
            return true;
        '''

        def scrollJs = '''
            const card = document.querySelector(arguments[0]);
            if (!card) return false;

            let container = card.parentElement;
            while (container) {
                const scrollable = /^(auto|scroll|overlay)$/.test(getComputedStyle(container).overflowY);
                if (scrollable && container.scrollHeight > container.clientHeight + 1) break;
                container = container.parentElement;
            }
            container = container || document.scrollingElement;
            if (!container || container.clientHeight <= 0) return false;

            const before = container.scrollTop;
            const bottom = container.scrollHeight - container.clientHeight;
            if (bottom - before <= 1) return false;
            container.scrollTo({
                top: Math.min(bottom, before + Math.max(1, Math.floor(container.clientHeight * 0.8))),
                behavior: 'instant'
            });
            return container.scrollTop > before;
        '''

        def resumeIdOf = { String url ->
            def uri = URI.create(url)
            def path = uri.rawPath =~ /\/resume\/detail(?:\/([^\/]+))?\/?$/
            if (!path.find()) return null
            def query = (uri.rawQuery ?: '') =~ /(?:^|&)resumeId=([^&]+)/
            if (query.find()) return URLDecoder.decode(query.group(1), 'UTF-8')
            return path.group(1) ? URLDecoder.decode(path.group(1).replace('+', '%2B'), 'UTF-8') : null
        }

        return browserManage.with(account, channel) { op ->
            def checkLogin = {
                if (op.currentUrl().split('[?#]', 2)[0].contains('/Revision/login')) {
                    throw new IllegalStateException('当前未登录')
                }
            }

            try {
                op.open(channel, navSelector, timeout)
            } catch (RuntimeException e) {
                checkLogin()
                throw e
            }
            checkLogin()

            if (!op.isVisible(inputSelector)) op.click(menuSelector, timeout)
            op.input(inputSelector, keyword, timeout)
            op.click(buttonSelector, timeout)

            def listReady = { op.isVisible(itemSelector) || op.isVisible(emptySelector) }
            if (!op.waitNetworkIdle(timeout) || !op.waitUntil(listReady, timeout)) {
                throw new IllegalStateException('搜索结果未就绪')
            }
            if (op.isVisible(emptySelector) && !op.isVisible(itemSelector)) return []

            def searchTab = op.currentTab()
            def searchPage = op.currentUrl().split('[?#]', 2)[0]
            def onSearchPage = { op.currentUrl().split('[?#]', 2)[0] == searchPage }
            def iterator = op.virtualListIterator(Integer.MAX_VALUE, 4,
                { browser -> browser.executeScript(windowJs, itemSelector, pickAttribute) },
                { row -> row.key },
                { round ->
                    if (op.executeScript(scrollJs, itemSelector) != Boolean.TRUE) return false
                    op.randomWait(500, 800)
                    return true
                }
            )

            def results = []
            def collectedIds = new HashSet()
            boolean searchLost = false
            long attempts = 0
            long maxAttempts = maxCount * 3L
            while (!searchLost && results.size() < maxCount && attempts < maxAttempts && iterator.hasNext()) {
                def row = iterator.next()
                attempts++
                if (row.resumeId && collectedIds.contains(row.resumeId)) continue

                def beforeTabs = new HashSet(op.listTabs())
                String detailTab = null
                try {
                    if (op.executeScript(windowJs, itemSelector, pickAttribute, row.key) != Boolean.TRUE) {
                        throw new IllegalStateException('当前窗口无法唯一定位候选人')
                    }
                    op.click(pickSelector, timeout)
                    if (!op.waitUntil({
                        if (!onSearchPage()) return true
                        def added = op.listTabs().findAll { !beforeTabs.contains(it) }
                        if (added.size() != 1) return false
                        detailTab = added[0]
                        return true
                    }, timeout)) {
                        throw new IllegalStateException('点击后未打开详情页')
                    }
                    if (detailTab != null) op.switchTab(detailTab)
                    if (!op.waitUntil({ resumeIdOf(op.currentUrl()) != null }, timeout) ||
                            !op.waitElement(detailSelector, timeout)) {
                        throw new IllegalStateException('简历详情未就绪')
                    }
                    def resumeId = resumeIdOf(op.currentUrl())
                    if (!resumeId || (row.resumeId && row.resumeId != resumeId)) {
                        throw new IllegalStateException('详情页简历 ID 与候选人不符')
                    }
                    if (collectedIds.contains(resumeId)) continue

                    def png = op.screenshotElement(detailSelector, timeout)
                    def shot = artifacts.upload(png, 'image/png', "简历-${resumeId}".toString(), 'screenshot')
                    collectedIds << resumeId
                    results << [name: row.name, resumeId: resumeId, key: row.key, resumeFile: shot.uri]
                } catch (Exception e) {
                    log.warn('采集候选人详情失败: {}', e.message)
                } finally {
                    try {
                        if (detailTab != null) {
                            if (!op.listTabs().contains(searchTab)) {
                                throw new IllegalStateException('搜索页签已关闭')
                            }
                            op.switchTab(searchTab)
                            op.closeTab(detailTab)
                        } else if (!onSearchPage()) {
                            op.back()
                        }
                        if (!op.waitUntil({ op.currentTab() == searchTab && onSearchPage() && listReady() }, timeout)) {
                            throw new IllegalStateException('搜索列表未恢复')
                        }
                        op.executeScript('document.querySelectorAll(arguments[0]).forEach(el => el.removeAttribute(arguments[1]));',
                            '[' + pickAttribute + ']', pickAttribute)
                    } catch (Exception e) {
                        searchLost = true
                        log.warn('返回搜索列表失败，停止采集: {}', e.message)
                    }
                }
            }
            return results
        }
    }
]
