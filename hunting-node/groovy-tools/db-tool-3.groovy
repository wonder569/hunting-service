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
