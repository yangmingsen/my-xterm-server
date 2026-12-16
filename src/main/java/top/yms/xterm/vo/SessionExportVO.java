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
    /** v2 起每条会话带 folderPath，可在导入时还原文件夹层级；v1 文件仍可导入（全部平铺） */
    private Integer version = 2;
    private LocalDateTime exportedAt = LocalDateTime.now();
    private String groupName;

    /** 本次导出是否包含凭据明文 */
    private boolean includeCredentials;

    /** 风险/格式提示 */
    private String note;

    /** 导出根下所有子文件夹的相对路径（含空文件夹），用于导入时还原目录结构 */
    private List<String> folders;

    private List<HostExportVO> sessions;
}
