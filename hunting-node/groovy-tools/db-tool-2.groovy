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
