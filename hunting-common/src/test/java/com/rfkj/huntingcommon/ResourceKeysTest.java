package com.rfkj.huntingcommon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资源键规则测试。重点保证与节点既有 Profile 目录名兼容：
 * 现网已登录的目录是 13569829700_rd6_zhaopin_com / 13569829700_image_baidu_com，
 * 规则变更不能让这些目录失效。
 */
class ResourceKeysTest {

    @Test
    void keepsExistingProfileDirectoryNames() {
        assertEquals("13569829700_rd6_zhaopin_com",
                ResourceKeys.profileKey("13569829700", "https://rd6.zhaopin.com"));
        assertEquals("13569829700_image_baidu_com",
                ResourceKeys.profileKey("13569829700", "https://image.baidu.com/"));
    }

    @Test
    void protocolPathAndCaseDoNotChangeKey() {
        String expected = "13569829700_rd6_zhaopin_com";
        assertEquals(expected, ResourceKeys.profileKey("13569829700", "rd6.zhaopin.com"));
        assertEquals(expected, ResourceKeys.profileKey("13569829700", "https://rd6.zhaopin.com/app/search?x=1"));
        assertEquals(expected, ResourceKeys.profileKey("13569829700", "HTTPS://RD6.ZHAOPIN.COM"));
        assertEquals(expected, ResourceKeys.profileKey(" 13569829700 ", " https://rd6.zhaopin.com "));
    }

    @Test
    void nonDefaultPortIsPartOfKey() {
        assertEquals("acc_example_com_8443",
                ResourceKeys.profileKey("acc", "https://example.com:8443"));
        assertNotEquals(ResourceKeys.channelKey("https://example.com"),
                ResourceKeys.channelKey("https://example.com:8443"));
        // 默认端口不追加后缀
        assertEquals(ResourceKeys.channelKey("https://example.com"),
                ResourceKeys.channelKey("https://example.com:443"));
    }

    @Test
    void unparseableChannelFallsBackWithoutThrowing() {
        String key = ResourceKeys.channelKey("about:blank");
        assertTrue(key.startsWith("about_blank_"), key);
        assertEquals(key, ResourceKeys.channelKey("about:blank"));
        assertNotEquals(key, ResourceKeys.channelKey("about:blank2"));
    }

    @Test
    void blankInputsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> ResourceKeys.profileKey("", "https://a.com"));
        assertThrows(IllegalArgumentException.class, () -> ResourceKeys.profileKey("acc", " "));
        assertThrows(IllegalArgumentException.class, () -> ResourceKeys.channelKey(null));
    }

    @Test
    void overlongCombinationIsRejected() {
        String longAccount = "1".repeat(200);
        String longChannel = "a".repeat(60) + ".com";
        assertThrows(IllegalArgumentException.class, () -> ResourceKeys.profileKey(longAccount, longChannel));
    }

    @Test
    void profileDirectoryStaysInsideRoot(@TempDir Path root) {
        Path dir = ResourceKeys.profileDirectory(root, "13569829700", "https://rd6.zhaopin.com");
        assertEquals(root.resolve("13569829700_rd6_zhaopin_com"), dir);
        assertThrows(IllegalArgumentException.class,
                () -> ResourceKeys.resolveProfileDirectory(root, "../escape"));
        assertThrows(IllegalArgumentException.class,
                () -> ResourceKeys.resolveProfileDirectory(root, "a/b"));
    }
}