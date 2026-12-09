package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.ChannelDto;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.repo.ChannelRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 渠道列表数据源。
 */
@Service
@RequiredArgsConstructor
public class ChannelTableService extends AbstractTableService<Channel, Integer, ChannelRepo, ChannelDto> {

    private final ChannelRepo channelRepo;

    @Override
    protected ChannelRepo repository() {
        return channelRepo;
    }

    @Override
    protected List<String> searchFields() {
        return List.of("channelName", "channelUrl", "loginType", "channelDesc");
    }

    @Override
    protected Map<String, String> sortableFields() {
        return Map.of(
                "id", "id",
                "channelName", "channelName",
                "channelUrl", "channelUrl",
                "loginType", "loginType",
                "weight", "weight",
                "channelDesc", "channelDesc"
        );
    }

    @Override
    protected Map<String, String> filterFields() {
        return Map.of(
                "channelName", "channelName",
                "channelUrl", "channelUrl",
                "loginType", "loginType",
                "weight", "weight",
                "channelDesc", "channelDesc"
        );
    }

    @Override
    protected Function<Channel, ChannelDto> mapper() {
        return ChannelDto::of;
    }
}
