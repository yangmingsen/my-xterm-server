package top.yms.xterm.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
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

    @Valid
    @NotEmpty(message = "导入的会话列表不能为空")
    private List<HostDTO> sessions;
}
