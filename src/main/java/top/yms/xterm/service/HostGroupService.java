package top.yms.xterm.service;

import com.baomidou.mybatisplus.extension.service.IService;
import top.yms.xterm.dto.GroupDTO;
import top.yms.xterm.entity.HostGroupEntity;

import java.util.List;

public interface HostGroupService extends IService<HostGroupEntity> {

    List<HostGroupEntity> listMyGroups();

    HostGroupEntity saveGroup(GroupDTO dto);

    void deleteGroup(String id);

    /** 移动文件夹到目标父目录下（拖拽用），parentId 为空表示移到树根 */
    void moveGroup(String id, String parentId);
}
