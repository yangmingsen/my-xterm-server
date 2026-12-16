package top.yms.xterm.ssh;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.exception.BusinessException;
import top.yms.xterm.service.HostService;
import top.yms.xterm.util.AesUtil;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * SSH 终端会话管理器：维护 terminalId -> TerminalSession，Redis 记录在线状态。
 */
@Component
@RequiredArgsConstructor
public class SshSessionManager {

    private static final Logger log = LoggerFactory.getLogger(SshSessionManager.class);
    private static final String ONLINE_KEY_PREFIX = "xterm:online:";

    private final HostService hostService;
    private final AesUtil aesUtil;
    private final StringRedisTemplate redisTemplate;

    @Value("${ssh.connect-timeout:10000}")
    private int connectTimeout;

    private final Map<String, TerminalSession> sessions = new ConcurrentHashMap<>();

    /**
     * 建立 SSH 连接，返回 terminalId
     */
    public String open(String hostId, String userId) {
        HostEntity host = hostService.getMyHost(hostId, userId);
        if (host == null) {
            throw new BusinessException(404, "会话不存在或无权限");
        }

        TerminalSession.AuthType authType = "key".equalsIgnoreCase(host.getAuthType())
                ? TerminalSession.AuthType.KEY : TerminalSession.AuthType.PASSWORD;
        String credential;
        String passphrase = aesUtil.decrypt(host.getPassphraseEnc());
        if (authType == TerminalSession.AuthType.KEY) {
            credential = aesUtil.decrypt(host.getPrivateKeyEnc());
        } else {
            credential = aesUtil.decrypt(host.getPasswordEnc());
        }
        if (credential == null || credential.isEmpty()) {
            throw new BusinessException(400, "未配置登录凭据");
        }

        TerminalSession session;
        try {
            session = TerminalSession.connect(
                    host.getHost(),
                    host.getPort() != null ? host.getPort() : 22,
                    host.getUsername(),
                    authType,
                    credential,
                    passphrase,
                    host.getEncoding(),
                    connectTimeout);
        } catch (Exception e) {
            log.error("SSH 连接失败 hostId={} host={}: {}", hostId, host.getHost(), e.getMessage());
            throw new BusinessException(500, "SSH 连接失败: " + e.getMessage());
        }

        String terminalId = UUID.randomUUID().toString().replace("-", "");
        sessions.put(terminalId, session);
        markOnline(userId, hostId, terminalId);
        log.info("SSH 会话建立 terminalId={} user={} -> {}:{}", terminalId, userId, host.getHost(), host.getPort());
        return terminalId;
    }

    public TerminalSession get(String terminalId) {
        return sessions.get(terminalId);
    }

    /** 关闭并移除会话 */
    public void close(String terminalId, String userId) {
        TerminalSession session = sessions.remove(terminalId);
        if (session != null) {
            session.close();
        }
        if (userId != null) {
            redisDel(userId, terminalId);
        }
        log.debug("SSH 会话移除 terminalId={}", terminalId);
    }

    /** 当前在线会话数 */
    public long onlineCount() {
        return sessions.size();
    }

    private void markOnline(String userId, String hostId, String terminalId) {
        try {
            String key = ONLINE_KEY_PREFIX + userId;
            redisTemplate.opsForHash().put(key, terminalId, hostId);
            redisTemplate.expire(key, 24, TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("记录在线状态失败(不影响连接): {}", e.getMessage());
        }
    }

    private void redisDel(String userId, String terminalId) {
        try {
            redisTemplate.opsForHash().delete(ONLINE_KEY_PREFIX + userId, terminalId);
        } catch (Exception e) {
            log.warn("清除在线状态失败: {}", e.getMessage());
        }
    }
}
