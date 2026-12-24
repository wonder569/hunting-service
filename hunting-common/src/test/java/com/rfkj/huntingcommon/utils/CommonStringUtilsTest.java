package com.rfkj.huntingcommon.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** MD5 工具测试：节点脚本同步依赖 md5 判断内容是否变化，必须稳定且为小写十六进制。 */
class CommonStringUtilsTest {

    @Test
    void md5IsStableLowercaseHex() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", CommonStringUtils.md5("abc"));
        assertEquals(32, CommonStringUtils.md5("任意中文内容").length());
        assertEquals(CommonStringUtils.md5("return [name: 't']"), CommonStringUtils.md5("return [name: 't']"));
        assertNotEquals(CommonStringUtils.md5("a"), CommonStringUtils.md5("b"));
    }

    @Test
    void emptyContentHasKnownDigest() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", CommonStringUtils.md5(""));
    }
}