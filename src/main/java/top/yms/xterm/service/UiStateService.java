package top.yms.xterm.service;

import top.yms.xterm.entity.UiStateEntity;

/**
 * UI 工作状态存取（服务端备份，支持换浏览器同步）
 */
public interface UiStateService {

    /** 读取当前用户的 UI 状态；无记录返回 null */
    UiStateEntity getMyState();

    /** 保存当前用户的 UI 状态（存在则更新，不存在则插入） */
    void saveMyState(String stateJson, Long savedAt);
}
