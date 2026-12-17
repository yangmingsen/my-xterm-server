package top.yms.xterm.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * UI 工作状态：按用户保存一份序列化的 JSON（tab / 左侧视图 / SFTP 路径等）。
 * 主键直接使用 user_id，每个用户一条记录，无逻辑删除。
 */
@Data
@TableName("t_ui_state")
public class UiStateEntity implements Serializable {

    @TableId
    private String userId;

    private String stateJson;

    private Long savedAt;

    private LocalDateTime updateTime;
}
