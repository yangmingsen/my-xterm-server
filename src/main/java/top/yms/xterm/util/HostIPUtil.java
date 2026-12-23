package top.yms.xterm.util;

import java.net.InetAddress;

/**
 * 获取本机 IP，用于跨域白名单自动追加本机来源。
 */
public class HostIPUtil {
    public static String getLocalIP() {
        try {
            InetAddress ip = InetAddress.getLocalHost();
            return ip.getHostAddress();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
