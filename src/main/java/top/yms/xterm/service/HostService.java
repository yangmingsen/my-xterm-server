package top.yms.xterm.service;

import com.baomidou.mybatisplus.extension.service.IService;
import top.yms.xterm.dto.HostDTO;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.vo.HostVO;

import java.util.List;

public interface HostService extends IService<HostEntity> {

    /** 当前用户的会话列表（按用户隔离） */
    List<HostVO> listMyHosts();

    /** 保存会话（新增/编辑，凭据加密，归属当前用户） */
    HostVO saveHost(HostDTO dto);

    /** 删除会话（校验归属） */
    void deleteHost(String id);

    /** 根据 id 获取属于当前用户的会话实体（含解密凭据） */
    HostEntity getMyHost(String id);

    /** 根据 id + 显式 userId 获取会话（WebSocket 线程无 ThreadLocal 时使用） */
    HostEntity getMyHost(String id, String userId);
}
