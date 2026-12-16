package top.yms.xterm.service;

import com.baomidou.mybatisplus.extension.service.IService;
import top.yms.xterm.dto.GroupDTO;
import top.yms.xterm.entity.HostGroupEntity;

import java.util.List;

public interface HostGroupService extends IService<HostGroupEntity> {

    List<HostGroupEntity> listMyGroups();

    HostGroupEntity saveGroup(GroupDTO dto);

    void deleteGroup(String id);
}
