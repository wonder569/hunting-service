package com.rfkj.huntingnode.utils;

import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;


@Slf4j
public final class DriverExtractor {
    private DriverExtractor() {
    }

    public static File extract(String resource, String fileName) throws IOException {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("资源不存在: " + resource);
            }
            String suffix = fileName.substring(fileName.lastIndexOf('.'));
            File tmp = File.createTempFile("selenium-", suffix);
            tmp.deleteOnExit();
            Files.copy(in, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            // tmp.setExecutable(true); // Linux/macOS 需要；Windows 忽略
            return tmp;
        }
    }
}

