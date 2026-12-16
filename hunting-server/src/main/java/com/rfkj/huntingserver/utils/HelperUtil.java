package com.rfkj.huntingserver.utils;


import java.net.URI;
import java.net.URISyntaxException;

public class HelperUtil {


    public static String getDefaultRuleKey(String account,String channel) {
        URI uri = null;
        try {
            uri = new URI(channel);
        } catch (URISyntaxException e) {
            throw new RuntimeException(e);
        }
        String host = uri.getHost();
        String hostKey = host.replaceAll("\\.","_");
        return account+"_"+hostKey;
    }
}
