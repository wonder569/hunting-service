import java.net.URLDecoder

return [
    name: '智联搜索候选人',
    description: '在智联招聘按关键词搜索候选人，逐个打开简历详情，提取结构化候选人信息并将 PDF 简历下载后上传到服务端',
    inputSchema: [
        type: 'object',
        properties: [
            account: [type: 'string', description: '账号'],
            keyword: [type: 'string', description: '搜索关键词，如岗位名称/技能'],
            channel: [type: 'string', description: '渠道类型/渠道首页，默认 rd6.zhaopin.com'],
            timeoutSeconds: [type: 'integer', description: '等待扫码登录/页面加载的秒数，默认 120'],
            downloadTimeoutSeconds: [type: 'integer', description: '等待简历文件下载完成的秒数，默认 30'],
            maxCount: [type: 'integer', description: '最多处理的候选人数量，默认 0 表示处理全部']
        ],
        required: ['account', 'keyword']
    ],
    handler: { Map args ->
        def accountNumber = args.accountNumber ?: args.account
        def channelValue = args.channel != null ? args.channel.toString().trim() : ''
        def rawChannel = (args.channelUrl ?: channelValue ?: 'rd6.zhaopin.com').toString().trim()
        def channelUrl = rawChannel.startsWith('http') ? rawChannel : 'https://' + rawChannel
        def source = channelValue ?: rawChannel
        def keyword = (args.keyword == null ? '' : args.keyword.toString()).trim()
        int timeoutSeconds = args.timeoutSeconds instanceof Number ? ((Number) args.timeoutSeconds).intValue() : 120
        int downloadTimeoutSeconds = args.downloadTimeoutSeconds instanceof Number ? ((Number) args.downloadTimeoutSeconds).intValue() : 30
        int maxCount = args.maxCount instanceof Number ? ((Number) args.maxCount).intValue() : 0

        if (!accountNumber) {
            return [ok: false, code: 'INVALID_ARGUMENT', msg: 'account 不能为空']
        }
        if (!keyword) {
            return [ok: false, code: 'INVALID_ARGUMENT', msg: 'keyword 不能为空',
                    data: [account: accountNumber, keyword: keyword]]
        }

        // 页面内动作的等待上限，避免沿用扫码登录的 120 秒导致单步卡太久
        int loadTimeout = Math.max(5, Math.min(timeoutSeconds, 20))

        // 1. 搜索菜单
        def searchMenuSelector = "a[href='/app/search']"
        // 2. 关键词搜索区域
        def keywordInputSelector = '.keyword-input-tag-item-input__input'
        // 原始选择器：.keyword-input-tag__btn.km-button.km-control.km-ripple-off.km-button--primary.km-button--filled
        // 只保留语义类，避免框架类名（km-ripple-off 等）变化导致定位失败
        def searchButtonSelector = '.keyword-input-tag__btn.km-button--primary'
        // 3. 搜索结果容器
        def resultListSelector = '.search-result .search-resume-list'
        // 列表中的候选人卡片（与 clickAt 的索引顺序一致）
        def cardSelector = '.search-result .search-resume-list .resume-item__content.resume-card-exp'
        // 4.1 点击卡片后弹出的简历对话框
        def previewSelector = '.km-modal__body .new-shortcut-resume--wrapper'
        // 4.2 对话框中的保存按钮
        def saveButtonSelector = '.new-resume-sidebar__actions-operate .resume-button.position-r'
        // 4.2 文件类型选择框（默认选中 PDF）
        def saveModalSelector = '.km-modal__wrapper.save-resume'
        def selectedFileTypeSelector = '.km-modal__wrapper.save-resume div .file-item.is-selected'
        // 4.3 文件类型选择框的确认按钮（第 2 个按钮）
        def confirmButtonSelector = '.km-modal__wrapper.save-resume .km-modal__footer button:nth-child(2)'
        // 保存后如果简历预览弹层仍停留，尝试关闭它，避免遮挡下一条候选人卡片
        def closePreviewScript = """
            (function() {
              var preview = document.querySelector('.km-modal__body .new-shortcut-resume--wrapper');
              if (!preview) return true;
              var wrapper = preview.closest('.km-modal__wrapper') || document;
              var close = wrapper.querySelector('.km-modal__close, .km-modal__header .km-modal__close, [class*="modal__close"]');
              if (close) { close.click(); return true; }
              var mask = wrapper.querySelector('.km-modal__mask');
              if (mask) { mask.click(); return true; }
              document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true}));
              return false;
            })()
        """

        // 解析地址栏 query 中的 resumeNumber，并做 URL 解码
        def parseResumeNumber = { String pageUrl ->
            if (pageUrl == null) return ''
            int queryStart = pageUrl.indexOf('?')
            if (queryStart < 0) return ''
            def query = pageUrl.substring(queryStart + 1)
            int hash = query.indexOf('#')
            if (hash >= 0) query = query.substring(0, hash)
            for (def part : query.split('&')) {
                int eq = part.indexOf('=')
                if (eq <= 0) continue
                def key = URLDecoder.decode(part.substring(0, eq), 'UTF-8')
                if (key == 'resumeNumber') {
                    return URLDecoder.decode(part.substring(eq + 1), 'UTF-8')
                }
            }
            return ''
        }

        // 候选人姓名：优先读取简历卡片/预览弹层中的姓名元素，取不到时退回卡片文本首行
        def nameSelectors = [
            '.new-shortcut-resume--wrapper .resume-name',
            '.new-shortcut-resume--wrapper [class*="resume-name"]',
            '.new-shortcut-resume--wrapper [class*="candidate-name"]',
            '.new-shortcut-resume--wrapper [class*="user-name"]',
            '.new-shortcut-resume--wrapper [class*="name"]',
            '.km-modal__body .new-shortcut-resume--wrapper [class*="name"]',
            '.search-result .search-resume-list .resume-item__content .resume-item__name',
            '.search-result .search-resume-list .resume-item__content [class*="name"]'
        ]
        def readNameScript = '''
            (function() {
              var list = document.querySelectorAll(arguments[0]);
              for (var i = 0; i < list.length; i++) {
                var el = list[i];
                if (!el || el.offsetParent === null) continue;
                var text = (el.innerText || el.textContent || '').replace(/\\s+/g, ' ').trim();
                if (text && text.length <= 30) return text;
              }
              return '';
            })()
        '''
        def readCandidateName = { flowInstance, String cardText ->
            for (def selector : nameSelectors) {
                try {
                    def value = flowInstance.js(readNameScript, selector)
                    if (value != null) {
                        def text = value.toString().trim()
                        if (text) return text
                    }
                } catch (Exception ignored) {
                }
            }
            def lines = (cardText ?: '').split(/\r?\n/)
            for (def line : lines) {
                def text = line.trim()
                if (text) return text
            }
            return ''
        }

        // 打开渠道首页；未登录跳转 passport.zhaopin.com 时等待扫码登录完成
        def flow = browserManage.start(args.accountId, accountNumber, channelUrl).open(channelUrl)
        def landedUrl = flow.url() ?: ''
        boolean needLogin = landedUrl.contains('passport.zhaopin.com')
        if (needLogin) {
            boolean loggedIn = flow.waitForUrlContains('rd6.zhaopin.com', timeoutSeconds)
            if (!loggedIn) {
                return [ok: false, code: 'LOGIN_TIMEOUT', msg: '等待扫码登录超时，请刷新二维码后重试',
                        data: [account: accountNumber, channel: channelUrl, url: flow.url(), needLogin: true]]
            }
        }

        // 点击搜索菜单，进入 https://rd6.zhaopin.com/app/search
        flow.click(searchMenuSelector)
        if (!flow.waitForSelector(keywordInputSelector, loadTimeout)) {
            return [ok: false, code: 'SEARCH_PAGE_TIMEOUT', msg: '进入智联搜索页超时',
                    data: [account: accountNumber, channel: channelUrl, url: flow.url(), needLogin: needLogin]]
        }

        // 输入关键词并点击搜索
        flow.input(keywordInputSelector, keyword)
        flow.sleep(300)
        flow.click(searchButtonSelector)

        if (!flow.waitForSelector(resultListSelector, loadTimeout)) {
            return [ok: false, code: 'RESULT_TIMEOUT', msg: '候选人搜索结果未加载',
                    data: [account: accountNumber, keyword: keyword, url: flow.url()]]
        }
        def resultUrl = flow.url()
        if (!flow.waitForSelector(cardSelector, Math.max(3, Math.min(loadTimeout, 10)))) {
            return [ok: true, data: [account: accountNumber, keyword: keyword, channel: channelUrl, source: source,
                                      url: resultUrl, total: 0, saved: 0, failed: 0, candidates: [], rows: []]]
        }

        // 读取候选人列表：text 为整张卡片文本
        flow.iterator(cardSelector, [text: '.'])
        def rows = flow.rows()
        int total = rows.size()
        int limit = maxCount > 0 ? Math.min(maxCount, total) : total
        int savedCount = 0
        int failedCount = 0
        boolean stopped = false
        def candidates = []

        for (int i = 0; i < total; i++) {
            def row = rows[i]
            row.index = (i + 1).toString()
            row.saved = 'false'
            row.source = source
            if (stopped || i >= limit) {
                row.code = stopped ? 'ABORTED' : 'SKIPPED'
                continue
            }
            boolean previewOpened = false
            try {
                // 4.1 点击候选人卡片，等待简历对话框弹出
                flow.clickAt(cardSelector, i)
                if (!flow.waitForSelector(previewSelector, loadTimeout)) {
                    failedCount++
                    row.code = 'RESUME_DIALOG_TIMEOUT'
                    row.msg = '打开简历对话框超时'
                    continue
                }
                previewOpened = true
                if (!flow.waitForSelector(saveButtonSelector, loadTimeout)) {
                    failedCount++
                    row.code = 'SAVE_BUTTON_TIMEOUT'
                    row.msg = '未找到保存简历按钮'
                    continue
                }

                // 详情打开后从地址栏解析 resumeNumber 作为渠道候选人稳定 ID
                def pageUrl = flow.url() ?: ''
                for (int wait = 0; wait < 10 && !pageUrl.contains('resumeNumber='); wait++) {
                    flow.sleep(200)
                    pageUrl = flow.url() ?: ''
                }
                def sourceUrl = pageUrl
                def externalId = parseResumeNumber(pageUrl)
                row.source_url = sourceUrl
                row.external_id = externalId
                if (!externalId) {
                    failedCount++
                    row.code = 'EXTERNAL_ID_NOT_FOUND'
                    row.msg = '详情地址栏未找到 resumeNumber 参数'
                    continue
                }
                def candidateName = readCandidateName(flow, row.text ?: '')
                row.name = candidateName

                // 4.2 记录下载目录快照，点击保存按钮并等待文件类型选择框弹出
                def beforeFiles = fileManage.snapshotDownloads()
                flow.click(saveButtonSelector)
                if (!flow.waitForSelector(saveModalSelector, loadTimeout)) {
                    failedCount++
                    row.code = 'SAVE_DIALOG_TIMEOUT'
                    row.msg = '保存简历弹窗未弹出'
                    continue
                }

                // 4.3 找到已选中的文件类型（默认 PDF）后点击确认按钮，触发文件下载到磁盘
                if (!flow.waitForSelector(selectedFileTypeSelector, 5)) {
                    failedCount++
                    row.code = 'FILE_TYPE_NOT_SELECTED'
                    row.msg = '未找到已选中的文件类型'
                    continue
                }
                flow.click(confirmButtonSelector)
                flow.sleep(300)

                // 等待新下载的简历文件完成，再上传到 hunting-server 换取在线访问地址
                def downloadedFile = fileManage.waitForNewDownload(beforeFiles, downloadTimeoutSeconds)
                if (!downloadedFile) {
                    failedCount++
                    row.code = 'DOWNLOAD_TIMEOUT'
                    row.msg = '等待简历文件下载超时'
                    continue
                }
                def uploaded = fileManage.upload(downloadedFile, [
                        source     : source,
                        external_id: externalId,
                        name       : candidateName,
                        source_url : sourceUrl
                ])
                if (uploaded == null || !uploaded.ok || !uploaded.url) {
                    failedCount++
                    row.code = (uploaded?.code ?: 'UPLOAD_FAILED').toString()
                    row.msg = (uploaded?.msg ?: '简历上传失败').toString()
                    continue
                }

                row.saved = 'true'
                row.fileType = uploaded.fileType ?: 'PDF'
                row.file = uploaded.url
                row.sha256 = uploaded.sha256
                row.size = uploaded.size
                savedCount++
                candidates << [
                        source     : source,
                        external_id: externalId,
                        name       : candidateName,
                        source_url : sourceUrl,
                        file       : uploaded.url
                ]
                flow.sleep(200)
            } catch (Exception e) {
                failedCount++
                row.code = 'PROCESS_ERROR'
                row.msg = e.message ?: e.class.simpleName
                // 步骤抛错后节点会重建浏览器会话，继续处理已无意义
                stopped = true
            } finally {
                // 等待保存弹窗关闭并清理可能残留的简历预览弹层，避免遮挡下一条
                if (previewOpened && !stopped) {
                    try {
                        flow.waitForSelectorGone(saveModalSelector, 3)
                        flow.js(closePreviewScript)
                        boolean previewClosed = flow.waitForSelectorGone(previewSelector, 3)
                        if (!previewClosed) {
                            row.warning = '简历预览弹层未关闭，后续候选人可能无法继续处理'
                            stopped = true
                        } else {
                            flow.sleep(200)
                        }
                    } catch (Exception closeError) {
                        row.warning = '关闭简历预览弹层失败：' + (closeError.message ?: closeError.class.simpleName)
                        stopped = true
                    }
                }
            }
        }

        return [ok: savedCount > 0 || failedCount == 0,
                data: [account: accountNumber, keyword: keyword, channel: channelUrl, source: source,
                       url: resultUrl, total: total, processed: limit,
                       saved: savedCount, failed: failedCount,
                       candidates: candidates, rows: rows]]
    }
]
