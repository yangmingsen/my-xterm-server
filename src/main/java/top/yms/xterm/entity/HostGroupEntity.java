package top.yms.xterm.entity;

import com.baomidou.mybatisplus.annotation.TableField;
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

    /** 父分组 id；为空表示根文件夹 */
    private String parentId;

    /** 排序号 */
    private Integer sortOrder;

    /** 是否为系统内置的「未分组」根文件夹（非数据库字段，由服务层计算） */
    @TableField(exist = false)
    private boolean builtin;
}
