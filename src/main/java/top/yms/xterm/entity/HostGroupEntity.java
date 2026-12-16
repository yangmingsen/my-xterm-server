package top.yms.xterm.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 会话分组（仿 MobaXterm 左侧文件夹）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_host_group")
public class HostGroupEntity extends BaseEntity {

    /** 所属用户 id */
    private String userId;

    /** 分组名称 */
    private String name;

    /** 排序号 */
    private Integer sortOrder;
}
