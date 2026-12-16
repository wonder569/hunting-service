package com.rfkj.huntingcommon.browser;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfilePathRulesTest {

    @Test
    void buildsStableKeyFromAccountAndChannelHost() {
        assertEquals("13569829700_rd6_zhaopin_com",
                ProfilePathRules.profileKey("13569829700", "https://rd6.zhaopin.com"));
        assertEquals("13569829700_rd6_zhaopin_com",
                ProfilePathRules.profileKey(" 13569829700 ", "rd6.zhaopin.com"));
        assertEquals("13569829700_rd6_zhaopin_com",
                ProfilePathRules.profileKey("13569829700", "https://RD6.ZHAOPIN.COM/login?from=x"));
    }

    @Test
    void keepsHyphenAndDotDistinct() {
        assertNotEquals(
                ProfilePathRules.profileKey("10086", "https://rd6.zhaopin.com"),
                ProfilePathRules.profileKey("10086", "https://rd6-zhaopin.com"));
    }

    @Test
    void resolvesUnderConfiguredRoot() {
        Path root = Path.of("C:/Users/test/.hunting");
        Path dir = ProfilePathRules.profileDirectory(root, "13569829700", "https://rd6.zhaopin.com");
        assertTrue(dir.startsWith(root.toAbsolutePath().normalize()));
        assertEquals("13569829700_rd6_zhaopin_com", dir.getFileName().toString());
    }

    @Test
    void rejectsInvalidProfileKeyAndPathTraversal() {
        Path root = Path.of("C:/Users/test/.hunting");
        assertThrows(IllegalArgumentException.class,
                () -> ProfilePathRules.resolveProfileDirectory(root, "../other"));
        assertThrows(IllegalArgumentException.class,
                () -> ProfilePathRules.profileKey("", "https://rd6.zhaopin.com"));
        assertThrows(IllegalArgumentException.class,
                () -> ProfilePathRules.profileKey("13569829700", " "));
    }
}
