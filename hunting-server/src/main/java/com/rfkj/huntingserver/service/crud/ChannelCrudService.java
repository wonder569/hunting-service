package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.dto.ChannelForm;
import com.rfkj.huntingserver.dto.OptionDto;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class ChannelCrudService {

    private final ChannelRepo channelRepo;

    @Transactional(readOnly = true)
    public List<OptionDto> options() {
        return channelRepo.findAll().stream()
                .sorted(Comparator.comparingInt((Channel channel) ->
                        channel.getWeight() == null ? 0 : channel.getWeight()).reversed())
                .map(channel -> new OptionDto(channel.getId(), channel.getChannelName()))
                .toList();
    }

    @Transactional(readOnly = true)
    public ChannelForm detail(Integer id) {
        return ChannelForm.of(findById(id));
    }

    public ChannelForm create(ChannelForm form) {
        Channel channel = new Channel();
        apply(channel, form);
        return ChannelForm.of(channelRepo.save(channel));
    }

    public ChannelForm update(Integer id, ChannelForm form) {
        Channel channel = findById(id);
        apply(channel, form);
        return ChannelForm.of(channelRepo.save(channel));
    }

    public void delete(Integer id) {
        channelRepo.delete(findById(id));
    }

    private Channel findById(Integer id) {
        return channelRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("渠道不存在，可能已被删除"));
    }

    private void apply(Channel channel, ChannelForm form) {
        channel.setChannelName(CrudValidation.requireText(form.channelName(), "渠道名称"));
        channel.setChannelUrl(CrudValidation.normalize(form.channelUrl()));
        channel.setLoginType(CrudValidation.normalize(form.loginType()));
        channel.setWeight(CrudValidation.nonNegative(form.weight(), 5, "权重"));
        channel.setChannelDesc(CrudValidation.normalize(form.channelDesc()));
    }
}
