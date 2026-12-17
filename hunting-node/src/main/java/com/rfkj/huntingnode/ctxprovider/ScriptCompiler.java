package com.rfkj.huntingnode.ctxprovider;

import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import jakarta.annotation.PreDestroy;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.customizers.SecureASTCustomizer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;


public class ScriptCompiler {
    private final ClassLoader parent;
    private final ConcurrentHashMap<CacheKey, Class<? extends Script>> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<List<String>, GroovyClassLoader> loaders = new ConcurrentHashMap<>();
    private final AtomicLong compilationCount = new AtomicLong();

    public ScriptCompiler(ClassLoader parent) {
        this.parent = Objects.requireNonNull(parent);
    }

    public Class<? extends Script> compile(String script, ScriptPolicy policy) {
        Objects.requireNonNull(script, "script");
        Objects.requireNonNull(policy, "policy");
        List<String> imports = List.copyOf(policy.allowClasses());
        CacheKey key = new CacheKey(hash(script), imports);
        return cache.computeIfAbsent(key, ignored -> {
            GroovyClassLoader loader = loaders.computeIfAbsent(imports, this::createLoader);
            // GroovyClassLoader's internal caches are not a substitute for serialized parsing.
            synchronized (loader) {
                compilationCount.incrementAndGet();
                Class<?> result = loader.parseClass(script, "DynamicTool_" + key.sourceHash() + ".groovy");
                if (!Script.class.isAssignableFrom(result)) {
                    throw new IllegalArgumentException("工具源码必须编译为 Groovy Script");
                }
                return result.asSubclass(Script.class);
            }
        });
    }

    public long compilationCount() {
        return compilationCount.get();
    }

    private GroovyClassLoader createLoader(List<String> imports) {
        SecureASTCustomizer sandbox = new SecureASTCustomizer();
        sandbox.setPackageAllowed(false);
        sandbox.setMethodDefinitionAllowed(false);
        // 注入的 Binding 变量（如 browserManage）在编译期为动态类型，开启该检查会拒绝其方法调用。
        sandbox.setIndirectImportCheckEnabled(false);
        sandbox.setImportsWhitelist(imports);
        sandbox.setStarImportsWhitelist(List.of());
        sandbox.setStaticImportsWhitelist(List.of());
        sandbox.setStaticStarImportsWhitelist(List.of());
        CompilerConfiguration configuration = new CompilerConfiguration();
        configuration.setSourceEncoding(StandardCharsets.UTF_8.name());
        configuration.addCompilationCustomizers(sandbox);
        return new GroovyClassLoader(parent, configuration);
    }

    static String hash(String source) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(source.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    @PreDestroy
    public void close() {
        cache.clear();
        for (GroovyClassLoader loader : new ArrayList<>(loaders.values())) {
            loader.clearCache();
            try {
                loader.close();
            } catch (java.io.IOException e) {
                throw new IllegalStateException("关闭 GroovyClassLoader 失败", e);
            }
        }
        loaders.clear();
    }

    private record CacheKey(String sourceHash, List<String> imports) {}
}
