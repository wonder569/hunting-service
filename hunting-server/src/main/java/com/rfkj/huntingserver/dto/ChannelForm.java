package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Channel;

/**
 * 渠道新增/编辑表单 DTO。
 */
public record ChannelForm(Integer id,
                          String channelName,
                          String channelUrl,
                          String loginType,
                          Integer weight,
                          String channelDesc) {

    public static ChannelForm of(Channel channel) {
        return new ChannelForm(channel.getId(), channel.getChannelName(), channel.getChannelUrl(),
                channel.getLoginType(), channel.getWeight(), channel.getChannelDesc());
    }
}
