package top.yms.xterm.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class GroupDTO {
    private String id;
    @NotBlank(message = "分组名称不能为空")
    private String name;

    /** 父文件夹 id；为空表示根目录 */
    private String parentId;

    private Integer sortOrder;
}
