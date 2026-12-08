package com.rfkj.huntingserver.utils;

import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.URISyntaxException;

@Slf4j
public class NetUtil {


    public static String getHost(String ip) {
        URI uri = null;
        String host = "";
        try {
            uri = new URI(ip);
            host = uri.getHost();
        } catch (URISyntaxException e) {
            log.error(e.getMessage());
            host = "";
        }
        return host;
    }
}
