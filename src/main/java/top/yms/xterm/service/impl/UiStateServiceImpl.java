package top.yms.xterm.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import top.yms.xterm.entity.UiStateEntity;
import top.yms.xterm.mapper.UiStateMapper;
import top.yms.xterm.service.UiStateService;
import top.yms.xterm.util.UserContext;

import java.time.LocalDateTime;

/**
 * UI 工作状态服务实现。按 UserContext 中的 userId 隔离，每个用户一条记录。
 */
@Service
@RequiredArgsConstructor
public class UiStateServiceImpl implements UiStateService {

    private final UiStateMapper uiStateMapper;

    @Override
    public UiStateEntity getMyState() {
        String userId = UserContext.getUserId();
        if (userId == null || userId.isBlank()) return null;
        return uiStateMapper.selectById(userId);
    }

    @Override
    public void saveMyState(String stateJson, Long savedAt) {
        String userId = UserContext.getUserId();
        if (userId == null || userId.isBlank()) return;
        UiStateEntity entity = new UiStateEntity();
        entity.setUserId(userId);
        entity.setStateJson(stateJson);
        entity.setSavedAt(savedAt == null ? System.currentTimeMillis() : savedAt);
        entity.setUpdateTime(LocalDateTime.now());
        // 存在则更新，不存在则插入（按主键 user_id）
        UiStateEntity existing = uiStateMapper.selectById(userId);
        if (existing == null) {
            uiStateMapper.insert(entity);
        } else {
            uiStateMapper.updateById(entity);
        }
    }
}
