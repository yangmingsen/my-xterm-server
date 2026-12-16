package top.yms.xterm.ssh;

import net.schmizz.sshj.SSHClient;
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
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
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
            if (authType == AuthType.KEY) {
                KeyProvider keyProvider = loadPrivateKey(credential, passphrase);
                client.authPublickey(username, keyProvider);
            } else {
                client.authPassword(username, credential);
            }

            Session session = client.startSession();
            session.allocateDefaultPTY();
            String enc = (encoding == null || encoding.isBlank()) ? "UTF-8" : encoding;
            // env 请求部分服务器会拒绝，失败不影响连接，忽略即可
            try { session.setEnvVar("LANG", enc.toUpperCase().contains("UTF") ? "en_US.UTF-8" : enc); } catch (Exception ignored) {}
            try { session.setEnvVar("TERM", "xterm-256color"); } catch (Exception ignored) {}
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
     * 调整 PTY 窗口大小。SSHJ 0.39 未暴露公共 API，通过反射调用
     * SessionChannel.requestWindowChange(cols, rows, 0, 0)。
     */
    public void resize(int cols, int rows) {
        if (closed.get()) return;
        try {
            if (session instanceof SessionChannel) {
                Method m = SessionChannel.class.getDeclaredMethod(
                        "requestWindowChange", int.class, int.class, int.class, int.class);
                m.setAccessible(true);
                m.invoke(session, cols, rows, 0, 0);
            }
        } catch (Exception e) {
            log.debug("resize PTY 失败(可忽略): {}", e.getMessage());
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
