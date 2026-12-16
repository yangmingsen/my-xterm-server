package top.yms.xterm.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import top.yms.xterm.common.R;
import top.yms.xterm.ssh.SftpService;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * SFTP 文件管理接口
 */
@RestController
@RequestMapping("/api/sftp")
@RequiredArgsConstructor
public class FileController {

    private final SftpService sftpService;

    @GetMapping("/list")
    public R<List<SftpService.FileItem>> list(@RequestParam String hostId,
                                              @RequestParam(required = false) String path) {
        return R.ok(sftpService.list(hostId, path));
    }

    @GetMapping("/download")
    public ResponseEntity<byte[]> download(@RequestParam String hostId,
                                           @RequestParam String path) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        sftpService.download(hostId, path, out);
        String filename = path.substring(path.lastIndexOf('/') + 1);
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(out.toByteArray());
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

    @PostMapping("/rename")
    public R<Void> rename(@RequestParam String hostId,
                          @RequestParam String from,
                          @RequestParam String to) {
        sftpService.rename(hostId, from, to);
        return R.ok();
    }
}
