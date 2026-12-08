package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ChannelService extends AbstractCrudService<Channel> {
    private final AccountRepo accountRepo;

    public ChannelService(ChannelRepo repository, AccountRepo accountRepo) {
        super(repository, repository, Channel.class, Channel::setId,
                "id", "channelName", "channelUrl", "loginType", "weight", "channelDesc");
        this.accountRepo = accountRepo;
    }

    @Override
    @Transactional
    public Channel create(Channel channel) {
        applyDefaultWeight(channel);
        return super.create(channel);
    }

    @Override
    @Transactional
    public Channel update(Integer id, Channel channel) {
        applyDefaultWeight(channel);
        return super.update(id, channel);
    }

    @Override
    @Transactional
    public void delete(Integer id) {
        if (accountRepo.existsByRelateChannel(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "渠道仍关联账号，不能删除");
        }
        super.delete(id);
    }

    private void applyDefaultWeight(Channel channel) {
        if (channel.getWeight() == null) {
            channel.setWeight(5);
        }
    }
}
