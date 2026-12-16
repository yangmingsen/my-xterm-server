package top.yms.xterm.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.yms.xterm.dto.HostDTO;
import top.yms.xterm.entity.HostEntity;
import top.yms.xterm.exception.BusinessException;
import top.yms.xterm.mapper.HostMapper;
import top.yms.xterm.service.HostService;
import top.yms.xterm.util.AesUtil;
import top.yms.xterm.util.UserContext;
import top.yms.xterm.vo.HostVO;

import java.util.List;

@Service
@RequiredArgsConstructor
public class HostServiceImpl extends ServiceImpl<HostMapper, HostEntity> implements HostService {

    private final AesUtil aesUtil;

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

        entity.setGroupId(StringUtils.hasText(dto.getGroupId()) ? dto.getGroupId() : null);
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
