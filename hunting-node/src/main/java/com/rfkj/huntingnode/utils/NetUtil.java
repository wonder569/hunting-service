package com.rfkj.huntingnode.utils;

import java.io.IOException;
import java.net.ServerSocket;

public class NetUtil {

    public static int findFreePortInRange(int minPort, int maxPort) {
        for (int port = minPort; port <= maxPort; port++) {
            if (isPortAvailable(port)) {
                return port;
            }
        }
        throw new RuntimeException("No free port found in range " + minPort + "-" + maxPort);
    }

    private static boolean isPortAvailable(int port) {
        try (ServerSocket socket = new ServerSocket(port)) {
            // 设置地址重用，确保端口释放后能尽快再次使用
            socket.setReuseAddress(true);
            return true;
        } catch (IOException e) {
            // 端口被占用或无法绑定
            return false;
        }
    }
}
