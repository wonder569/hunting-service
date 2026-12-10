package com.rfkj.huntingserver.config;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.entity.GroovyScript;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.event.GroovyScriptChangedEvent;
import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.repo.UserRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;

/**
 * 初始化默认管理员与演示数据（表为空时才写入）。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DataInitializer implements CommandLineRunner {

    private final UserRepo userRepo;
    private final ChannelRepo channelRepo;
    private final EdgeNodeRepo edgeNodeRepo;
    private final AccountRepo accountRepo;
    private final TaskRepo taskRepo;
    private final CandidateRepo candidateRepo;
    private final GroovyScriptRepo groovyScriptRepo;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional
    public void run(String... args) {
        seedAdminUser();
        seedDemoData();
        seedGroovyTools();
    }

    private void seedAdminUser() {
        if (userRepo.count() > 0) {
            return;
        }
        User user = new User();
        user.setUsername("admin");
        user.setPassword("admin123");
        user.setEmail("admin@example.com");
        user.setPhone("");
        user.setEnabled(true);
        userRepo.save(user);
        log.warn("已创建默认管理员账号 admin / admin123，请在生产环境及时修改密码");
    }

    private void seedDemoData() {
        if (channelRepo.count() == 0) {
            channelRepo.save(channel("BOSS直聘", "https://www.zhipin.com", "PASSWORD", 9, "主渠道，覆盖互联网岗位"));
            channelRepo.save(channel("猎聘", "https://www.liepin.com", "PASSWORD", 7, "中高端岗位"));
            channelRepo.save(channel("脉脉", "https://maimai.cn", "QR_CODE", 5, "社交渠道，用于补量"));
        }
        if (edgeNodeRepo.count() == 0) {
            edgeNodeRepo.save(node("华东节点-01", "http://10.0.0.11:9100", "token-east-01"));
            edgeNodeRepo.save(node("华南节点-01", "http://10.0.0.12:9100", "token-south-01"));
        }
        if (accountRepo.count() == 0) {
            Channel boss = channelRepo.findAll().stream().findFirst().orElse(null);
            EdgeNode node = edgeNodeRepo.findAll().stream().findFirst().orElse(null);
            accountRepo.save(account("boss_demo_01", "演示账号一", "BOSS 渠道采集账号", 3,
                    boss == null ? null : boss.getId(), node == null ? null : node.getId()));
            accountRepo.save(account("liepin_demo_01", "演示账号二", "猎聘渠道采集账号", 0,
                    boss == null ? null : boss.getId(), null));
        }
        if (taskRepo.count() == 0) {
            taskRepo.save(task("trace-20261209-0001", "task-1001", "COLLECT", "RUNNING", 50, 18, 6));
            taskRepo.save(task("trace-20261209-0002", "task-1002", "UPLOAD", "SUCCESS", 30, 30, 30));
            taskRepo.save(task("trace-20261209-0003", "task-1003", "CHAT", "PENDING", 20, 0, 0));
        }
        if (candidateRepo.count() == 0) {
            candidateRepo.save(candidate("BOSS直聘", "张三", "Java 后端工程师", "5 年经验，熟悉 Spring 体系",
                    "已沟通", "138****0001", true, "https://example.com/c/1"));
            candidateRepo.save(candidate("猎聘", "李四", "算法工程师", "推荐/NLP 方向",
                    "已经获取简历", "139****0002", true, "https://example.com/c/2"));
            candidateRepo.save(candidate("脉脉", "王五", "前端工程师", "Vue/React，中后台经验",
                    "未回复", "137****0003", false, "https://example.com/c/3"));
        }
    }

    /**
     * Seed small, self-contained Selenium examples that are useful for validating the
     * database -> webhook -> hunting-node MCP tool pipeline.  Existing records are never
     * overwritten, so editing a demo tool in the admin page is safe across restarts.
     */
    private void seedGroovyTools() {
        seedGroovyTool("百度关键词搜索", "使用 Selenium 4 打开百度并提取搜索结果标题、链接和摘要",
                "1.1", baiduSearchScript());
        seedGroovyTool("百度图片检索", "使用 Selenium 4 打开百度图片并提取图片地址和标题",
                "1.1", baiduImageSearchScript());
    }

    private void seedGroovyTool(String title, String description, String version, String content) {
        GroovyScript existing = groovyScriptRepo.findByTitle(title).orElse(null);
        if (existing != null) {
            // 仅迁移本程序早期生成的 1.0 示例脚本；管理员自行编辑过的内容不覆盖。
            if ("1.0".equals(existing.getVersion())
                    && existing.getScriptContent() != null
                    && existing.getScriptContent().contains("--headless=new")) {
                existing.setDescription(description);
                existing.setVersion(version);
                existing.setScriptContent(content);
                existing.setMd5(md5(content));
                existing = groovyScriptRepo.save(existing);
                log.info("已迁移 Groovy Selenium 工具到 {}: {}", version, title);
            }
            // 即使脚本已经存在，也在每次服务启动时发出同步事件，确保 node 重启/丢失文件后能够恢复。
            eventPublisher.publishEvent(new GroovyScriptChangedEvent(
                    GroovyScriptChangedEvent.CHANGE, existing.getId(), existing.getTitle(), existing.getMd5()));
            return;
        }
        GroovyScript script = new GroovyScript();
        script.setTitle(title);
        script.setDescription(description);
        script.setVersion(version);
        script.setActivated("Y");
        script.setScriptContent(content);
        script.setMd5(md5(content));
        GroovyScript saved = groovyScriptRepo.save(script);
        eventPublisher.publishEvent(new GroovyScriptChangedEvent(
                GroovyScriptChangedEvent.ADD, saved.getId(), saved.getTitle(), saved.getMd5()));
        log.info("已初始化 Groovy Selenium 工具: {}", title);
    }

    private String baiduSearchScript() {
        return """
                import java.net.URLEncoder
                import java.nio.charset.StandardCharsets
                import java.time.Duration
                import org.openqa.selenium.By
                import org.openqa.selenium.WebDriver
                import org.openqa.selenium.WebElement
                import org.openqa.selenium.chrome.ChromeDriver
                import org.openqa.selenium.chrome.ChromeOptions
                import org.openqa.selenium.support.ui.ExpectedConditions
                import org.openqa.selenium.support.ui.WebDriverWait
                
                return [
                    name: 'baidu-search',
                    description: '使用 Selenium 4 搜索百度关键词并返回结果',
                    inputSchema: [
                        type: 'object',
                        properties: [
                            keyword: [type: 'string', description: '百度搜索关键词'],
                            limit: [type: 'integer', description: '最多返回条数，默认 10，最大 20']
                        ],
                        required: ['keyword']
                    ],
                    handler: { args ->
                        String keyword = String.valueOf(args?.keyword ?: '').trim()
                        if (!keyword) {
                            return [error: 'keyword 不能为空']
                        }
                        int limit = Math.min(Math.max((args?.limit ?: 10) as int, 1), 20)
                        WebDriver driver = null
                        try {
                            ChromeOptions options = new ChromeOptions()
                            String browserBinary = System.getProperty('hunting.browser.binary')
                            if (browserBinary) {
                                options.setBinary(browserBinary)
                            }
                            options.setCapability('webSocketUrl', Boolean.parseBoolean(
                                    System.getProperty('hunting.selenium.bidi', 'true')))
                            if (Boolean.parseBoolean(System.getProperty('hunting.browser.headless', 'false'))) {
                                options.addArguments('--headless=new')
                            }
                            options.addArguments('--no-sandbox', '--disable-dev-shm-usage',
                                    '--window-size=1440,1200')
                            driver = new ChromeDriver(options)
                            String url = 'https://www.baidu.com/s?wd=' +
                                    URLEncoder.encode(keyword, StandardCharsets.UTF_8)
                            driver.get(url)
                            new WebDriverWait(driver, Duration.ofSeconds(15))
                                    .until(ExpectedConditions.presenceOfElementLocated(By.cssSelector('body')))
                            
                            List<WebElement> cards = driver.findElements(By.cssSelector('div.result, div.c-container'))
                            def results = cards.take(limit).collect { WebElement card ->
                                List<WebElement> links = card.findElements(By.cssSelector('h3 a'))
                                WebElement link = links ? links[0] : null
                                String title = link?.getText()?.trim()
                                String href = link?.getAttribute('href')
                                String text = card.getText()?.trim()
                                [title: title ?: '', url: href ?: '', snippet: text ?: '']
                            }.findAll { item -> item.title || item.url }
                            [keyword: keyword, count: results.size(), results: results]
                        } catch (Exception e) {
                            [error: '百度搜索执行失败', detail: e.message ?: e.class.simpleName]
                        } finally {
                            if (driver != null) {
                                try {
                                    driver.quit()
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    }
                ]
                """;
    }

    private String baiduImageSearchScript() {
        return """
                import java.net.URLEncoder
                import java.nio.charset.StandardCharsets
                import java.time.Duration
                import org.openqa.selenium.By
                import org.openqa.selenium.WebDriver
                import org.openqa.selenium.WebElement
                import org.openqa.selenium.chrome.ChromeDriver
                import org.openqa.selenium.chrome.ChromeOptions
                import org.openqa.selenium.support.ui.ExpectedConditions
                import org.openqa.selenium.support.ui.WebDriverWait
                
                return [
                    name: 'baidu-image-search',
                    description: '使用 Selenium 4 搜索百度图片并返回图片地址',
                    inputSchema: [
                        type: 'object',
                        properties: [
                            keyword: [type: 'string', description: '百度图片搜索关键词'],
                            limit: [type: 'integer', description: '最多返回图片数，默认 10，最大 30']
                        ],
                        required: ['keyword']
                    ],
                    handler: { args ->
                        String keyword = String.valueOf(args?.keyword ?: '').trim()
                        if (!keyword) {
                            return [error: 'keyword 不能为空']
                        }
                        int limit = Math.min(Math.max((args?.limit ?: 10) as int, 1), 30)
                        WebDriver driver = null
                        try {
                            ChromeOptions options = new ChromeOptions()
                            String browserBinary = System.getProperty('hunting.browser.binary')
                            if (browserBinary) {
                                options.setBinary(browserBinary)
                            }
                            options.setCapability('webSocketUrl', Boolean.parseBoolean(
                                    System.getProperty('hunting.selenium.bidi', 'true')))
                            if (Boolean.parseBoolean(System.getProperty('hunting.browser.headless', 'false'))) {
                                options.addArguments('--headless=new')
                            }
                            options.addArguments('--no-sandbox', '--disable-dev-shm-usage',
                                    '--window-size=1440,1200')
                            driver = new ChromeDriver(options)
                            String url = 'https://image.baidu.com/search/index?tn=baiduimage&word=' +
                                    URLEncoder.encode(keyword, StandardCharsets.UTF_8)
                            driver.get(url)
                            new WebDriverWait(driver, Duration.ofSeconds(15))
                                    .until(ExpectedConditions.presenceOfElementLocated(By.cssSelector('img')))
                            
                            def images = driver.findElements(By.cssSelector('img')).collect { WebElement image ->
                                String imageUrl = ['data-imgurl', 'data-original', 'src']
                                        .collect { name -> image.getAttribute(name) }
                                        .find { value -> value?.startsWith('http') }
                                [url: imageUrl ?: '', title: image.getAttribute('alt') ?: '']
                            }.findAll { item -> item.url }
                                    .unique { item -> item.url }
                                    .take(limit)
                            [keyword: keyword, count: images.size(), images: images]
                        } catch (Exception e) {
                            [error: '百度图片搜索执行失败', detail: e.message ?: e.class.simpleName]
                        } finally {
                            if (driver != null) {
                                try {
                                    driver.quit()
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    }
                ]
                """;
    }

    private static String md5(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 算法不可用", e);
        }
    }

    private Channel channel(String name, String url, String loginType, int weight, String desc) {
        Channel channel = new Channel();
        channel.setChannelName(name);
        channel.setChannelUrl(url);
        channel.setLoginType(loginType);
        channel.setWeight(weight);
        channel.setChannelDesc(desc);
        return channel;
    }

    private EdgeNode node(String name, String url, String token) {
        EdgeNode node = new EdgeNode();
        node.setNodeName(name);
        node.setNodeUrl(url);
        node.setNodeToken(token);
        node.setLastActiveTime(new Date());
        return node;
    }

    private Account account(String number, String username, String desc, int chatProps,
                            Integer channelId, Integer nodeId) {
        Account account = new Account();
        account.setAccountNumber(number);
        account.setAccountPassword("demo-password");
        account.setAccountUsername(username);
        account.setAccountDesc(desc);
        account.setChatProps(chatProps);
        account.setRelateChannel(channelId);
        account.setRelateEdgeNode(nodeId);
        return account;
    }

    private Task task(String traceId, String taskId, String type, String status,
                      int target, int found, int uploaded) {
        Task task = new Task();
        task.setTraceId(traceId);
        task.setTaskId(taskId);
        task.setIdempotencyKey(traceId + ":" + taskId);
        task.setTaskType(type);
        task.setTaskStatus(status);
        task.setTargetCount(target);
        task.setFoundCount(found);
        task.setUploadedCount(uploaded);
        task.setParamsPayload("{\"keyword\":\"Java\",\"city\":\"深圳\"}");
        task.setResultPayload("{\"found\":" + found + ",\"uploaded\":" + uploaded + "}");
        return task;
    }

    private Candidate candidate(String source, String name, String job, String desc,
                                String chatStatus, String contact, boolean uploaded, String link) {
        Candidate candidate = new Candidate();
        candidate.setUniqueKey(name + "|" + job + "|" + source);
        candidate.setCandidateSource(source);
        candidate.setCandidateName(name);
        candidate.setCandidateJob(job);
        candidate.setCandidateDescription(desc);
        candidate.setCandidateResume("演示简历内容：" + name + " / " + job);
        candidate.setCandidateOnlineLink(link);
        candidate.setCandidateContact(contact);
        candidate.setCandidateChatStatus(chatStatus);
        candidate.setCandidateLastChatTime("2026-12-09 10:00:00");
        candidate.setCandidateIsUploaded(uploaded);
        return candidate;
    }
}
