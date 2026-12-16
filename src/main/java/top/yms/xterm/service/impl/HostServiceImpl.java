package top.yms.xterm.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.yms.xterm.config.SessionExportProperties;
import top.yms.xterm.dto.HostDTO;
import top.yms.xterm.dto.SessionImportDTO;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.entity.HostGroupEntity;
import top.yms.xterm.exception.BusinessException;
import top.yms.xterm.mapper.HostGroupMapper;
import top.yms.xterm.mapper.HostMapper;
import top.yms.xterm.service.HostService;
import top.yms.xterm.util.AesUtil;
import top.yms.xterm.util.GroupUtil;
import top.yms.xterm.util.UserContext;
import top.yms.xterm.vo.HostExportVO;
import top.yms.xterm.vo.HostVO;
import top.yms.xterm.vo.SessionExportVO;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class HostServiceImpl extends ServiceImpl<HostMapper, HostEntity> implements HostService {

    private final AesUtil aesUtil;
    private final HostGroupMapper hostGroupMapper;
    private final SessionExportProperties exportProperties;

    @Override
    public List<HostVO> listMyHosts() {
        List<HostEntity> entities = list(Wrappers.<HostEntity>lambdaQuery()
                .eq(HostEntity::getUserId, UserContext.getUserId())
                .orderByAsc(HostEntity::getSortOrder)
                .orderByDesc(HostEntity::getCreateTime));
        return entities.stream().map(this::toVO).toList();
    }

    @Override
    public HostVO saveHost(HostDTO dto) {
        String userId = UserContext.getUserId();
        HostEntity entity;
        if (StringUtils.hasText(dto.getId())) {
            entity = getMyHost(dto.getId());
            if (entity == null) {
                throw new BusinessException(404, "会话不存在");
            }
        } else {
            entity = new HostEntity();
            entity.setUserId(userId);
        }

        // 分组现在都是真实文件夹：空 groupId 视为内置「未分组」
        String targetGroupId = StringUtils.hasText(dto.getGroupId())
                ? dto.getGroupId()
                : GroupUtil.defaultGroupId(userId);
        getMyGroup(targetGroupId);
        entity.setGroupId(targetGroupId);
        entity.setName(dto.getName());
        entity.setHost(dto.getHost());
        entity.setPort(dto.getPort() != null ? dto.getPort() : 22);
        entity.setUsername(dto.getUsername());
        entity.setAuthType(StringUtils.hasText(dto.getAuthType()) ? dto.getAuthType() : "password");
        entity.setEncoding(StringUtils.hasText(dto.getEncoding()) ? dto.getEncoding() : "UTF-8");
        entity.setColor(dto.getColor());
        entity.setRemark(dto.getRemark());
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);

        boolean keep = Boolean.TRUE.equals(dto.getKeepCredential());
        if (!keep) {
            entity.setPasswordEnc(aesUtil.encrypt(dto.getPassword()));
            entity.setPrivateKeyEnc(aesUtil.encrypt(dto.getPrivateKey()));
            entity.setPassphraseEnc(aesUtil.encrypt(dto.getPassphrase()));
        }

        saveOrUpdate(entity);
        return toVO(entity);
    }

    @Override
    public void deleteHost(String id) {
        HostEntity entity = getMyHost(id);
        if (entity == null) {
            throw new BusinessException(404, "会话不存在");
        }
        removeById(id);
    }

    @Override
    public SessionExportVO exportSessions(String groupId) {
        String userId = UserContext.getUserId();
        HostGroupEntity group = getMyGroup(groupId);

        // 导出当前文件夹及其所有子文件夹下的会话
        Set<String> groupIds = collectGroupIds(group.getId(), userId);
        var query = Wrappers.<HostEntity>lambdaQuery()
                .eq(HostEntity::getUserId, userId)
                .in(HostEntity::getGroupId, groupIds)
                .orderByAsc(HostEntity::getSortOrder)
                .orderByDesc(HostEntity::getCreateTime);

        List<HostExportVO> sessions = list(query).stream().map(this::toExportVO).toList();

        SessionExportVO vo = new SessionExportVO();
        vo.setGroupName(group.getName());
        vo.setIncludeCredentials(exportProperties.isIncludeCredentials());
        vo.setNote(exportProperties.isIncludeCredentials()
                ? "包含密码/私钥明文，请妥善保管此文件"
                : "出于安全考虑，不包含密码/私钥等凭据");
        vo.setSessions(sessions);
        return vo;
    }

    @Override
    public int importSessions(SessionImportDTO dto) {
        HostGroupEntity group = getMyGroup(dto.getGroupId());
        int count = 0;
        for (HostDTO item : dto.getSessions()) {
            if (item == null) {
                continue;
            }
            HostEntity entity = new HostEntity();
            entity.setUserId(UserContext.getUserId());
            entity.setGroupId(group.getId());
            entity.setName(item.getName());
            entity.setHost(item.getHost());
            entity.setPort(item.getPort() != null ? item.getPort() : 22);
            entity.setUsername(item.getUsername());
            entity.setAuthType(StringUtils.hasText(item.getAuthType()) ? item.getAuthType() : "password");
            entity.setEncoding(StringUtils.hasText(item.getEncoding()) ? item.getEncoding() : "UTF-8");
            entity.setColor(item.getColor());
            entity.setRemark(item.getRemark());
            entity.setSortOrder(item.getSortOrder() != null ? item.getSortOrder() : count);
            // 导入进来的凭据是明文，这里按原有规则加密落库
            entity.setPasswordEnc(aesUtil.encrypt(item.getPassword()));
            entity.setPrivateKeyEnc(aesUtil.encrypt(item.getPrivateKey()));
            entity.setPassphraseEnc(aesUtil.encrypt(item.getPassphrase()));
            save(entity);
            count++;
        }
        return count;
    }

    private HostGroupEntity getMyGroup(String groupId) {
        String userId = UserContext.getUserId();
        String targetId = (!StringUtils.hasText(groupId) || "__ungrouped__".equals(groupId))
                ? GroupUtil.defaultGroupId(userId)
                : groupId;
        HostGroupEntity group = hostGroupMapper.selectOne(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getId, targetId)
                .eq(HostGroupEntity::getUserId, userId));
        if (group == null) {
            throw new BusinessException(404, "分组不存在");
        }
        return group;
    }

    /** 收集目标文件夹及其所有后代 id，用于「从当前文件夹导出全部会话」 */
    private Set<String> collectGroupIds(String rootId, String userId) {
        List<HostGroupEntity> groups = hostGroupMapper.selectList(Wrappers.<HostGroupEntity>lambdaQuery()
                .eq(HostGroupEntity::getUserId, userId));
        Map<String, List<String>> children = groups.stream()
                .filter(g -> StringUtils.hasText(g.getParentId()))
                .collect(Collectors.groupingBy(
                        HostGroupEntity::getParentId,
                        Collectors.mapping(HostGroupEntity::getId, Collectors.toList())));

        Set<String> result = new LinkedHashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            String id = stack.pop();
            if (!result.add(id)) {
                continue;
            }
            stack.addAll(children.getOrDefault(id, List.of()));
        }
        return result;
    }

    private HostExportVO toExportVO(HostEntity entity) {
        HostExportVO vo = new HostExportVO();
        vo.setName(entity.getName());
        vo.setHost(entity.getHost());
        vo.setPort(entity.getPort());
        vo.setUsername(entity.getUsername());
        vo.setAuthType(entity.getAuthType());
        vo.setEncoding(entity.getEncoding());
        vo.setColor(entity.getColor());
        vo.setRemark(entity.getRemark());
        vo.setSortOrder(entity.getSortOrder());
        vo.setHasPassword(StringUtils.hasText(entity.getPasswordEnc()));
        vo.setHasPrivateKey(StringUtils.hasText(entity.getPrivateKeyEnc()));
        if (exportProperties.isIncludeCredentials()) {
            vo.setPassword(aesUtil.decrypt(entity.getPasswordEnc()));
            vo.setPrivateKey(aesUtil.decrypt(entity.getPrivateKeyEnc()));
            vo.setPassphrase(aesUtil.decrypt(entity.getPassphraseEnc()));
        }
        return vo;
    }

    @Override
    public HostEntity getMyHost(String id) {
        return getMyHost(id, UserContext.getUserId());
    }

    @Override
    public HostEntity getMyHost(String id, String userId) {
        if (!StringUtils.hasText(id)) {
            return null;
        }
        return getOne(Wrappers.<HostEntity>lambdaQuery()
                .eq(HostEntity::getId, id)
                .eq(HostEntity::getUserId, userId));
    }

    private HostVO toVO(HostEntity entity) {
        HostVO vo = new HostVO();
        BeanUtils.copyProperties(entity, vo, "passwordEnc", "privateKeyEnc", "passphraseEnc");
        vo.setHasPassword(StringUtils.hasText(entity.getPasswordEnc()));
        vo.setHasPrivateKey(StringUtils.hasText(entity.getPrivateKeyEnc()));
        return vo;
    }
}
