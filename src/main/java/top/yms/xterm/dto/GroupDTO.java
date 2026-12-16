package top.yms.xterm.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class GroupDTO {
    private String id;
    @NotBlank(message = "分组名称不能为空")
    private String name;
    private Integer sortOrder;
}
