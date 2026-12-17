package top.yms.xterm.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import top.yms.xterm.common.R;
import top.yms.xterm.ssh.SftpService;
import top.yms.xterm.ssh.UploadProgressTracker;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * SFTP 文件管理接口
 */
@RestController
@RequestMapping("/api/sftp")
@RequiredArgsConstructor
public class FileController {

    private final SftpService sftpService;
    private final UploadProgressTracker uploadProgressTracker;

    /** 一次连接解析绝对路径 + 列目录，减少 tab 切换时的 SSH 连接次数 */
    @GetMapping("/browse")
    public R<SftpService.BrowseResult> browse(@RequestParam String hostId,
                                              @RequestParam(required = false) String path) {
        return R.ok(sftpService.browse(hostId, path));
    }

    /** 当前会话用户的 home 目录（SFTP canonicalize(".")） */
    @GetMapping("/home")
    public R<String> home(@RequestParam String hostId) {
        return R.ok(sftpService.home(hostId));
    }

    @GetMapping("/list")
    public R<List<SftpService.FileItem>> list(@RequestParam String hostId,
                                              @RequestParam(required = false) String path) {
        return R.ok(sftpService.list(hostId, path));
    }

    @GetMapping("/download")
    public ResponseEntity<byte[]> download(@RequestParam String hostId,
                                           @RequestParam String path,
                                           @RequestParam(defaultValue = "false") boolean directory) {
        SftpService.DownloadFile file = sftpService.downloadEntry(hostId, path, directory);
        String encoded = URLEncoder.encode(file.filename(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.data().length)
                .body(file.data());
    }

    /** 流式下载单个文件：先 stat 设置 Content-Length，再边读 SFTP 边写响应，前端实时显示进度 */
    @GetMapping("/stream")
    public ResponseEntity<StreamingResponseBody> stream(@RequestParam String hostId,
                                                        @RequestParam String path) {
        long size = sftpService.fileSize(hostId, path);
        String name = path.substring(path.lastIndexOf('/') + 1);
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        // StreamingResponseBody 在异步线程执行，无 UserContext ThreadLocal，显式传 userId
        String userId = top.yms.xterm.util.UserContext.getUserId();
        StreamingResponseBody body = out -> sftpService.streamFile(hostId, path, out, userId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(size)
                .body(body);
    }

    @PostMapping("/upload")
    public R<Void> upload(@RequestParam String hostId,
                          @RequestParam(required = false) String dir,
                          @RequestParam("file") MultipartFile file) {
        try (var in = file.getInputStream()) {
            sftpService.upload(hostId, dir, file.getOriginalFilename(), in);
        } catch (Exception e) {
            throw new top.yms.xterm.exception.BusinessException("上传失败: " + e.getMessage());
        }
        return R.ok();
    }

    /** 上传本地文件夹：files 与 paths 顺序一一对应，paths 是保留子目录的相对路径。
     *  uploadId 可选，用于前端轮询后端写入远端 SFTP 的真实进度。 */
    @PostMapping("/upload-files")
    public R<Void> uploadFiles(@RequestParam String hostId,
                               @RequestParam(required = false) String dir,
                               @RequestParam("paths") List<String> paths,
                               @RequestParam("files") List<MultipartFile> files,
                               @RequestParam(required = false) String uploadId) {
        long total = 0;
        for (MultipartFile file : files) total += file.getSize();
        uploadProgressTracker.start(uploadId, total);
        List<java.io.InputStream> streams = new ArrayList<>();
        try {
            for (MultipartFile file : files) streams.add(file.getInputStream());
            sftpService.uploadFiles(hostId, dir, paths, streams, uploadId);
        } catch (IOException e) {
            throw new top.yms.xterm.exception.BusinessException("读取上传文件失败: " + e.getMessage());
        } finally {
            for (java.io.InputStream in : streams) {
                try { in.close(); } catch (IOException ignored) {}
            }
            uploadProgressTracker.remove(uploadId);
        }
        return R.ok();
    }

    /** 查询上传进度（后端写入远端 SFTP 的字节数），前端与 xhr 上传进度拼成端到端进度 */
    @GetMapping("/upload-progress")
    public R<UploadProgressTracker.Progress> uploadProgress(@RequestParam String uploadId) {
        return R.ok(uploadProgressTracker.get(uploadId));
    }

    @PostMapping("/mkdir")
    public R<Void> mkdir(@RequestParam String hostId, @RequestParam String path) {
        sftpService.mkdir(hostId, path);
        return R.ok();
    }

    @PostMapping("/delete")
    public R<Void> delete(@RequestParam String hostId,
                          @RequestParam String path,
                          @RequestParam(defaultValue = "false") boolean directory) {
        sftpService.delete(hostId, path, directory);
        return R.ok();
    }

    /** 批量删除：请求体为 [{path, directory}, ...]，一次 SSH 连接完成 */
    @PostMapping("/delete-many")
    public R<Void> deleteMany(@RequestParam String hostId,
                              @RequestBody List<SftpService.DeleteTarget> targets) {
        sftpService.deleteMany(hostId, targets);
        return R.ok();
    }

    @PostMapping("/rename")
    public R<Void> rename(@RequestParam String hostId,
                          @RequestParam String from,
                          @RequestParam String to) {
        sftpService.rename(hostId, from, to);
        return R.ok();
    }
}
