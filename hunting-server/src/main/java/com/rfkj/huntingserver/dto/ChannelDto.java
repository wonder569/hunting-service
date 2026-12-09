package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Channel;

/**
 * 渠道列表 DTO。
 */
public record ChannelDto(Integer id,
                         String channelName,
                         String channelUrl,
                         String loginType,
                         Integer weight,
                         String channelDesc) {

    public static ChannelDto of(Channel channel) {
        return new ChannelDto(
                channel.getId(),
                channel.getChannelName(),
                channel.getChannelUrl(),
                channel.getLoginType(),
                channel.getWeight(),
                channel.getChannelDesc()
        );
    }
}
