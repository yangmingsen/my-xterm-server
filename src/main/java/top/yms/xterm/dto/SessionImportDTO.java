package top.yms.xterm.dto;

import jakarta.validation.Valid;
import lombok.Data;

import java.util.List;

/**
 * 会话批量导入请求
 */
@Data
public class SessionImportDTO {

    /**
     * 导入目标分组 id；为空表示未分组。
     * 导入时所有会话都会被放进该分组，忽略会话自身的 groupId / id。
     */
    private String groupId;

    /** 可选：要一并重建的子文件夹相对路径（含空文件夹） */
    private List<String> folders;

    /** 会话列表；允许为空（当 JSON 只包含空文件夹结构时） */
    @Valid
    private List<HostDTO> sessions;
}
