package top.yms.xterm.ssh;

import lombok.RequiredArgsConstructor;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.sftp.*;
import net.schmizz.sshj.transport.verification.PromiscuousVerifier;
import net.schmizz.sshj.userauth.keyprovider.KeyProvider;
import net.schmizz.sshj.userauth.keyprovider.OpenSSHKeyFile;
import net.schmizz.sshj.userauth.keyprovider.PKCS8KeyFile;
import net.schmizz.sshj.userauth.password.PasswordUtils;
import org.springframework.stereotype.Service;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.exception.BusinessException;
import top.yms.xterm.service.HostService;
import top.yms.xterm.util.AesUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * SFTP 文件管理：每次操作建立短连接，简单可靠。
 */
@Service
@RequiredArgsConstructor
public class SftpService {

    private final HostService hostService;
    private final AesUtil aesUtil;

    public record FileItem(String name, String path, boolean directory, long size, long modified) {}

    private SSHClient connect(String hostId) {
        HostEntity host = hostService.getMyHost(hostId);
        if (host == null) {
            throw new BusinessException(404, "会话不存在或无权限");
        }
        SSHClient client = new SSHClient();
        client.addHostKeyVerifier(new PromiscuousVerifier());
        client.setConnectTimeout(10000);
        try {
            client.connect(host.getHost(), host.getPort() != null ? host.getPort() : 22);
            if ("key".equalsIgnoreCase(host.getAuthType())) {
                client.authPublickey(host.getUsername(), loadKey(host));
            } else {
                client.authPassword(host.getUsername(), aesUtil.decrypt(host.getPasswordEnc()));
            }
            return client;
        } catch (Exception e) {
            try { client.close(); } catch (Exception ignored) {}
            throw new BusinessException(500, "SFTP 连接失败: " + e.getMessage());
        }
    }

    private KeyProvider loadKey(HostEntity host) throws IOException {
        String key = aesUtil.decrypt(host.getPrivateKeyEnc());
        String pass = aesUtil.decrypt(host.getPassphraseEnc());
        var pf = (pass == null || pass.isEmpty()) ? null : PasswordUtils.createOneOff(pass.toCharArray());
        if (key.contains("OPENSSH PRIVATE KEY")) {
            OpenSSHKeyFile kf = new OpenSSHKeyFile();
            kf.init(new StringReader(key), pf);
            return kf;
        }
        PKCS8KeyFile kf = new PKCS8KeyFile();
        kf.init(new StringReader(key), pf);
        return kf;
    }

    /** 列出目录 */
    public List<FileItem> list(String hostId, String path) {
        String dir = (path == null || path.isBlank()) ? "." : path;
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            List<FileItem> items = new ArrayList<>();
            for (RemoteResourceInfo info : sftp.ls(dir)) {
                String name = info.getName();
                if (".".equals(name) || "..".equals(name)) continue;
                FileAttributes attrs = info.getAttributes();
                String fullPath = normPath(dir) + name;
                items.add(new FileItem(name, fullPath, info.isDirectory(), attrs.getSize(), attrs.getMtime()));
            }
            items.sort((a, b) -> {
                if (a.directory() != b.directory()) return a.directory() ? -1 : 1;
                return a.name().compareToIgnoreCase(b.name());
            });
            return items;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "读取目录失败: " + e.getMessage());
        }
    }

    private String normPath(String dir) {
        if (dir.equals("/")) return "/";
        return dir.endsWith("/") ? dir : dir + "/";
    }

    /** 下载文件：写入输出流 */
    public void download(String hostId, String path, OutputStream out) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            try (RemoteFile rf = sftp.open(path, EnumSet.of(OpenMode.READ))) {
                byte[] buf = new byte[16384];
                long offset = 0;
                int n;
                while ((n = rf.read(offset, buf, 0, buf.length)) > 0) {
                    out.write(buf, 0, n);
                    offset += n;
                }
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "下载失败: " + e.getMessage());
        }
    }

    /** 上传文件：从输入流读取 */
    public void upload(String hostId, String dir, String filename, InputStream in) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            String target = (dir == null || dir.isBlank() || ".".equals(dir))
                    ? filename : (dir.endsWith("/") ? dir + filename : dir + "/" + filename);
            try (RemoteFile rf = sftp.open(target, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC))) {
                byte[] buf = new byte[16384];
                long offset = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    rf.write(offset, buf, 0, n);
                    offset += n;
                }
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "上传失败: " + e.getMessage());
        }
    }

    public void mkdir(String hostId, String path) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            sftp.mkdir(path);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "新建目录失败: " + e.getMessage());
        }
    }

    public void delete(String hostId, String path, boolean directory) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            if (directory) sftp.rmdir(path); else sftp.rm(path);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "删除失败: " + e.getMessage());
        }
    }

    public void rename(String hostId, String from, String to) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            sftp.rename(from, to);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "重命名失败: " + e.getMessage());
        }
    }
}
