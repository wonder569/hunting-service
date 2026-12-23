package com.rfkj.huntingnode.util;

import java.net.URI;

public class NetUtil {

    public static String getKey(String channel) {
        String host = channel.contains("://") ? URI.create(channel).getHost() : channel.trim();
        int slash = host.indexOf('/');
        if (slash >= 0) host = host.substring(0, slash);
        return host.replace(".", "_");
    }
}
