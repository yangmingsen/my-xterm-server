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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * SFTP 文件管理：每次操作建立短连接，简单可靠。
 */
@Service
@RequiredArgsConstructor
public class SftpService {

    private final HostService hostService;
    private final AesUtil aesUtil;
    private final UploadProgressTracker uploadProgressTracker;

    public record FileItem(String name, String path, boolean directory, long size, long modified) {}

    /** 下载结果：目录会被打成 zip，文件保持原名 */
    public record DownloadFile(String filename, String contentType, byte[] data) {}

    /** 一次连接内解析绝对路径并列出目录，避免 tab 切换时建立两次 SSH 连接 */
    public record BrowseResult(String path, List<FileItem> files) {}

    /** 批量删除项：path 为绝对路径，directory 标记是否目录 */
    public record DeleteTarget(String path, boolean directory) {}

    private static final int MAX_DEPTH = 32;
    private static final long MAX_TRANSFER_BYTES = 500L * 1024 * 1024;

    private SSHClient connect(String hostId) {
        return connect(hostId, null);
    }

    /** 显式 userId：供 StreamingResponseBody 等异步线程使用（线程无 UserContext ThreadLocal） */
    private SSHClient connect(String hostId, String userId) {
        HostEntity host = (userId == null)
                ? hostService.getMyHost(hostId)
                : hostService.getMyHost(hostId, userId);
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
            return listFiles(sftp, dir);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "读取目录失败: " + e.getMessage());
        }
    }

    /** 一次连接完成 canonicalize + ls，返回绝对路径和文件列表 */
    public BrowseResult browse(String hostId, String path) {
        String dir = (path == null || path.isBlank()) ? "." : path;
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            String canonical = sftp.canonicalize(dir);
            if (canonical == null || canonical.isBlank()) canonical = dir;
            return new BrowseResult(canonical, listFiles(sftp, canonical));
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "读取目录失败: " + e.getMessage());
        }
    }

    private List<FileItem> listFiles(SFTPClient sftp, String dir) throws IOException {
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
    }

    /** 解析当前会话用户的 home 目录绝对路径（如 /root、/home/yms） */
    public String home(String hostId) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            String home = sftp.canonicalize(".");
            return (home == null || home.isBlank()) ? "." : home;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "读取 home 目录失败: " + e.getMessage());
        }
    }

    private String normPath(String dir) {
        if (dir.equals("/")) return "/";
        return dir.endsWith("/") ? dir : dir + "/";
    }

    /** 下载文件或目录；目录递归打成 zip 返回 */
    public DownloadFile downloadEntry(String hostId, String path, boolean directoryHint) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            String name = baseName(path);
            FileMode.Type type = sftp.stat(path).getType();
            // 以服务端 stat 结果为准，避免前端 directory 标记过期导致误下载
            boolean directory = type == FileMode.Type.DIRECTORY
                    || (directoryHint && type == FileMode.Type.UNKNOWN);
            if (directory) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                    long[] total = new long[1];
                    writeDirToZip(sftp, path, name, zip, total, 0);
                }
                return new DownloadFile(name + ".zip", "application/zip", bytes.toByteArray());
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            copyRemoteFile(sftp, path, bytes, new long[1]);
            return new DownloadFile(name, "application/octet-stream", bytes.toByteArray());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "下载失败: " + e.getMessage());
        }
    }

    /** 查询文件大小（流式下载用它设置 Content-Length，前端据此算进度） */
    public long fileSize(String hostId, String path) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            FileAttributes attrs = sftp.stat(path);
            if (attrs.getSize() > MAX_TRANSFER_BYTES) {
                throw new BusinessException(500, "文件超过 500MB，已终止下载");
            }
            return attrs.getSize();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "读取文件信息失败: " + e.getMessage());
        }
    }

    /** 流式下载单个文件：边读 SFTP 边写入响应输出流，前端可实时看到进度 */
    public void streamFile(String hostId, String path, OutputStream out) {
        streamFile(hostId, path, out, null);
    }

    /** 流式下载（异步线程用显式 userId 校验会话归属） */
    public void streamFile(String hostId, String path, OutputStream out, String userId) {
        try (SSHClient client = connect(hostId, userId); SFTPClient sftp = client.newSFTPClient()) {
            if (sftp.stat(path).getType() == FileMode.Type.DIRECTORY) {
                throw new BusinessException(500, "该路径是目录，请使用目录下载");
            }
            copyRemoteFile(sftp, path, out, new long[1]);
            out.flush();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "下载失败: " + e.getMessage());
        }
    }

    private void writeDirToZip(SFTPClient sftp, String dir, String zipPrefix,
                               ZipOutputStream zip, long[] total, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new BusinessException(500, "目录层级超过 " + MAX_DEPTH + " 层，已终止下载");
        }
        for (RemoteResourceInfo info : sftp.ls(dir)) {
            String entryName = info.getName();
            if (".".equals(entryName) || "..".equals(entryName)) continue;
            String childPath = joinPath(dir, entryName);
            // 符号链接不跟进，避免循环；如需下载链接目标请直接打开目标文件
            if (sftp.lstat(childPath).getType() == FileMode.Type.SYMLINK) continue;
            String zipName = zipPrefix + "/" + entryName;
            if (info.isDirectory()) {
                zip.putNextEntry(new ZipEntry(zipName + "/"));
                zip.closeEntry();
                writeDirToZip(sftp, childPath, zipName, zip, total, depth + 1);
            } else {
                zip.putNextEntry(new ZipEntry(zipName));
                copyRemoteFile(sftp, childPath, zip, total);
                zip.closeEntry();
            }
        }
    }

    private void copyRemoteFile(SFTPClient sftp, String path, OutputStream out, long[] total) throws IOException {
        try (RemoteFile rf = sftp.open(path, EnumSet.of(OpenMode.READ))) {
            byte[] buf = new byte[16384];
            long offset = 0;
            int n;
            while ((n = rf.read(offset, buf, 0, buf.length)) > 0) {
                total[0] += n;
                if (total[0] > MAX_TRANSFER_BYTES) {
                    throw new BusinessException(500, "下载内容超过 500MB，已终止");
                }
                out.write(buf, 0, n);
                offset += n;
            }
        }
    }

    private String baseName(String path) {
        String p = path == null ? "" : path.replace('\\', '/');
        int idx = p.lastIndexOf('/');
        String name = idx >= 0 ? p.substring(idx + 1) : p;
        if (name.isBlank() || ".".equals(name)) return "root";
        return name;
    }

    private String joinPath(String dir, String name) {
        if (dir == null || dir.isBlank() || ".".equals(dir)) return name;
        return dir.endsWith("/") ? dir + name : dir + "/" + name;
    }

    /** 上传单个文件：从输入流读取 */
    public void upload(String hostId, String dir, String filename, InputStream in) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            writeFile(sftp, joinPath(dir, safeRelativePath(filename)), in);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "上传失败: " + e.getMessage());
        }
    }

    /** 上传本地文件夹：paths 为相对路径（含子目录），自动创建缺失的父目录 */
    public void uploadFiles(String hostId, String dir, List<String> paths, List<InputStream> streams) {
        uploadFiles(hostId, dir, paths, streams, null);
    }

    /** 带进度上报的上传：uploadId 用于前端轮询写入 SFTP 的进度 */
    public void uploadFiles(String hostId, String dir, List<String> paths, List<InputStream> streams, String uploadId) {
        if (paths == null || streams == null || paths.size() != streams.size()) {
            throw new BusinessException(400, "上传参数不正确");
        }
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            for (int i = 0; i < paths.size(); i++) {
                String relative = safeRelativePath(paths.get(i));
                String target = joinPath(dir, relative);
                int slash = target.lastIndexOf('/');
                if (slash > 0) sftp.mkdirs(target.substring(0, slash));
                try (InputStream in = streams.get(i)) {
                    writeFile(sftp, target, in, uploadId);
                }
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "上传失败: " + e.getMessage());
        }
    }

    private void writeFile(SFTPClient sftp, String target, InputStream in) throws IOException {
        writeFile(sftp, target, in, null);
    }

    private void writeFile(SFTPClient sftp, String target, InputStream in, String uploadId) throws IOException {
        try (RemoteFile rf = sftp.open(target, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC))) {
            byte[] buf = new byte[16384];
            long offset = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                offset += n;
                if (offset > MAX_TRANSFER_BYTES) {
                    throw new BusinessException(500, "单个文件上传超过 500MB，已终止");
                }
                rf.write(offset - n, buf, 0, n);
                // 每写入一块就上报，前端可实时看到后端→远端 SFTP 的进度
                if (uploadId != null) uploadProgressTracker.advance(uploadId, n);
            }
        }
    }

    /** 相对路径校验：拒绝绝对路径和 ".."，防止写到目标目录之外 */
    private String safeRelativePath(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "文件名不能为空");
        }
        String path = raw.replace('\\', '/').replaceFirst("^/+", "");
        for (String segment : path.split("/")) {
            if (segment.equals("..") || segment.equals(".") || segment.isBlank()) {
                throw new BusinessException(400, "非法的相对路径: " + raw);
            }
        }
        return path;
    }

    public void mkdir(String hostId, String path) {
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            sftp.mkdirs(path);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "新建目录失败: " + e.getMessage());
        }
    }

    public void delete(String hostId, String path, boolean directory) {
        deleteMany(hostId, List.of(new DeleteTarget(path, directory)));
    }

    /** 一次连接批量删除多个文件/目录，避免逐项删除反复建立 SSH 连接 */
    public void deleteMany(String hostId, List<DeleteTarget> targets) {
        if (targets == null || targets.isEmpty()) return;
        try (SSHClient client = connect(hostId); SFTPClient sftp = client.newSFTPClient()) {
            for (DeleteTarget t : targets) {
                if (t == null || t.path() == null || t.path().isBlank()) continue;
                deleteRecursive(sftp, t.path(), t.directory(), 0);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "删除失败: " + e.getMessage());
        }
    }

    private void deleteRecursive(SFTPClient sftp, String path, boolean directory, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new BusinessException(500, "目录层级超过 " + MAX_DEPTH + " 层，已终止删除");
        }
        FileMode.Type type = sftp.lstat(path).getType();
        if (type == FileMode.Type.SYMLINK || (directory && type != FileMode.Type.DIRECTORY)) {
            sftp.rm(path);
            return;
        }
        if (type != FileMode.Type.DIRECTORY) {
            sftp.rm(path);
            return;
        }
        for (RemoteResourceInfo info : sftp.ls(path)) {
            String name = info.getName();
            if (".".equals(name) || "..".equals(name)) continue;
            deleteRecursive(sftp, joinPath(path, name), info.isDirectory(), depth + 1);
        }
        sftp.rmdir(path);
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
