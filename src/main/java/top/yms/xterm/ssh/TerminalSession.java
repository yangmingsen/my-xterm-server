package top.yms.xterm.ssh;

import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.connection.channel.direct.PTYMode;
import net.schmizz.sshj.connection.channel.direct.Session;
import net.schmizz.sshj.connection.channel.direct.SessionChannel;
import net.schmizz.sshj.transport.verification.PromiscuousVerifier;
import net.schmizz.sshj.userauth.keyprovider.KeyProvider;
import net.schmizz.sshj.userauth.keyprovider.OpenSSHKeyFile;
import net.schmizz.sshj.userauth.keyprovider.PKCS8KeyFile;
import net.schmizz.sshj.userauth.password.PasswordUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 单个 SSH 终端会话：封装 SSHClient / Session / Shell，提供读写、resize、关闭。
 * 读循环运行在 Java 21 虚拟线程上。
 */
public class TerminalSession {

    private static final Logger log = LoggerFactory.getLogger(TerminalSession.class);

    private final SSHClient client;
    private final Session session;
    private final Session.Shell shell;
    private final OutputStream out;
    private final InputStream in;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile Thread readerThread;

    public enum AuthType { PASSWORD, KEY }

    private TerminalSession(SSHClient client, Session session, Session.Shell shell) {
        this.client = client;
        this.session = session;
        this.shell = shell;
        this.out = shell.getOutputStream();
        this.in = shell.getInputStream();
    }

    /**
     * 建立 SSH 连接并打开交互 shell
     */
    public static TerminalSession connect(String host, int port, String username,
                                          AuthType authType, String credential, String passphrase,
                                          String encoding, int connectTimeout) throws IOException {
        SSHClient client = new SSHClient();
        client.addHostKeyVerifier(new PromiscuousVerifier());
        client.setConnectTimeout(connectTimeout);
        client.setTimeout(0);
        try {
            client.connect(host, port);
            // SSH 层心跳：每 30s 向服务端发一个 keepalive 全局请求，阻止服务端
            // ClientAliveInterval/CountMax 因长时间空闲把连接掐断（用户切走一会儿回来
            // 输入无反应、随后收到 closed，根因就在这里）。客户端也需按 SSH 协议
            // 回应服务端的 keepalive；SSHJ 内部已处理。间隔需小于服务端超时阈值。
            client.getConnection().getKeepAlive().setKeepAliveInterval(30_000);
            if (authType == AuthType.KEY) {
                KeyProvider keyProvider = loadPrivateKey(credential, passphrase);
                client.authPublickey(username, keyProvider);
            } else {
                client.authPassword(username, credential);
            }

            Session session = client.startSession();
            // 必须用 xterm-256color 建 PTY：SSHJ 的 allocateDefaultPTY() 用的是 vt100，
            // 而 less/vim 依据 TERM 决定是否进入备用屏(smcup/1049h)。vt100 下不进备用屏，
            // 退出后内容残留在主屏；xterm-256color 才能像 MobaXterm 那样退出即清屏。
            // TERM 放在 pty-req 里指定，不受部分服务器对 env 请求的拒绝影响。
            ((SessionChannel) session).allocatePTY("xterm-256color", 80, 24, 0, 0, Collections.<PTYMode, Integer>emptyMap());
            String enc = (encoding == null || encoding.isBlank()) ? "UTF-8" : encoding;
            try { session.setEnvVar("LANG", enc.toUpperCase().contains("UTF") ? "en_US.UTF-8" : enc); } catch (Exception ignored) {}
            Session.Shell shell = session.startShell();
            return new TerminalSession(client, session, shell);
        } catch (IOException e) {
            try { client.close(); } catch (Exception ignored) {}
            throw e;
        }
    }

    /** 从 PEM 字符串加载私钥（支持 OpenSSH / PKCS8） */
    private static KeyProvider loadPrivateKey(String pem, String passphrase) throws IOException {
        var passwordFinder = (passphrase == null || passphrase.isEmpty())
                ? null : PasswordUtils.createOneOff(passphrase.toCharArray());
        if (pem.contains("OPENSSH PRIVATE KEY")) {
            OpenSSHKeyFile keyFile = new OpenSSHKeyFile();
            keyFile.init(new StringReader(pem), passwordFinder);
            return keyFile;
        }
        PKCS8KeyFile keyFile = new PKCS8KeyFile();
        keyFile.init(new StringReader(pem), passwordFinder);
        return keyFile;
    }

    /** 向 shell 写入输入 */
    public synchronized void write(byte[] data) throws IOException {
        if (closed.get()) return;
        out.write(data);
        out.flush();
    }

    /**
     * 调整 PTY 窗口大小。
     * SSHJ 0.39 的公共 API 是 SessionChannel.changeWindowDimensions(cols, rows, widthPx, heightPx)，
     * 按 SSH window-change 协议顺序写入 width(列)/height(行)。
     * 注意：less/vim 等全屏程序依赖此尺寸布局，必须真正生效，否则只占终端左上角一小块。
     */
    public void resize(int cols, int rows) {
        if (closed.get()) return;
        try {
            if (session instanceof SessionChannel sc) {
                sc.changeWindowDimensions(cols, rows, 0, 0);
            }
        } catch (Exception e) {
            log.warn("resize PTY 失败: cols={} rows={} err={}", cols, rows, e.getMessage());
        }
    }

    /**
     * 启动读循环（虚拟线程）。onData 收到终端输出字节，onClose 在连接断开时回调。
     */
    public void startReadLoop(Consumer<byte[]> onData, Runnable onClose) {
        readerThread = Thread.ofVirtual()
                .name("ssh-reader-", 0)
                .start(() -> {
                    byte[] buf = new byte[8192];
                    try {
                        int n;
                        while (!closed.get() && (n = in.read(buf)) != -1) {
                            if (n > 0) {
                                byte[] chunk = new byte[n];
                                System.arraycopy(buf, 0, chunk, 0, n);
                                onData.accept(chunk);
                            }
                        }
                    } catch (Exception e) {
                        if (!closed.get()) {
                            log.debug("SSH 读循环结束: {}", e.getMessage());
                        }
                    } finally {
                        boolean wasOpen = closed.compareAndSet(false, true);
                        if (wasOpen) {
                            onClose.run();
                        }
                    }
                });
    }

    public boolean isClosed() {
        return closed.get();
    }

    /** 关闭会话，释放所有资源 */
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try { if (readerThread != null) readerThread.interrupt(); } catch (Exception ignored) {}
        try { shell.close(); } catch (Exception ignored) {}
        try { session.close(); } catch (Exception ignored) {}
        try { client.close(); } catch (Exception ignored) {}
        log.debug("SSH 会话已关闭");
    }
}
