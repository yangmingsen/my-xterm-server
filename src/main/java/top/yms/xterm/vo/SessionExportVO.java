package top.yms.xterm.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 文件夹会话导出文件根节点（JSON）
 */
@Data
public class SessionExportVO {

    private String type = "my-xterm-sessions";
    private Integer version = 1;
    private LocalDateTime exportedAt = LocalDateTime.now();
    private String groupName;

    /** 本次导出是否包含凭据明文 */
    private boolean includeCredentials;

    /** 风险/格式提示 */
    private String note;

    private List<HostExportVO> sessions;
}
