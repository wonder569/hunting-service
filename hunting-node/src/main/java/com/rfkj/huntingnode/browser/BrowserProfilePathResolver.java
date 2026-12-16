package com.rfkj.huntingnode.browser;

import com.rfkj.huntingnode.utils.ProfilePathRules;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 节点侧 Profile 目录解析器。
 *
 * <p>所有账号的 Profile 都固定在 {@code browser.profile-root} 下，目录名由
 * {@code accountNumber} + {@code channelUrl} 按统一规则生成；脚本不需要也不能自行指定路径。</p>
 */
@Component
public class BrowserProfilePathResolver {

    private final Path profileRoot;

    public BrowserProfilePathResolver(
            @Value("${browser.profile-root:${user.home}/.hunting}") String profileRoot) {
        this.profileRoot = Path.of(profileRoot).toAbsolutePath().normalize();
    }

    public Path getProfileRoot() {
        return profileRoot;
    }

    /** 兼容旧脚本：入参可能是 profileKey，也可能是节点本地绝对路径；都要求位于根目录内。 */
    public Path resolve(String profileKeyOrPath) {
        if (profileKeyOrPath == null || profileKeyOrPath.isBlank()) {
            throw new IllegalArgumentException("Profile 标识不能为空");
        }
        String value = profileKeyOrPath.trim();
        Path path = Path.of(value);
        if (path.isAbsolute()) {
            Path normalized = path.toAbsolutePath().normalize();
            if (!normalized.startsWith(profileRoot) || normalized.equals(profileRoot)) {
                throw new IllegalArgumentException("Profile 目录必须位于 " + profileRoot + " 下：" + value);
            }
            return normalized;
        }
        return ProfilePathRules.resolveProfileDirectory(profileRoot, value);
    }

    public String profileKey(String accountNumber, String channelUrl) {
        return ProfilePathRules.profileKey(accountNumber, channelUrl);
    }

    public Path resolveByAccountAndChannel(String accountNumber, String channelUrl) {
        return ProfilePathRules.profileDirectory(profileRoot, accountNumber, channelUrl);
    }
}
