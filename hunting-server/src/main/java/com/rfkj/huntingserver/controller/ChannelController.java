package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.service.ChannelService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/channels")
public class ChannelController {

    private final ChannelService channelService;

    public ChannelController(ChannelService channelService) {
        this.channelService = channelService;
    }

    @GetMapping
    public PageResult<Channel> page(@RequestParam Map<String, String> params) {
        return channelService.page(params);
    }

    @GetMapping("/{id}")
    public Channel detail(@PathVariable Integer id) {
        return channelService.findById(id);
    }

    @PostMapping
    public Channel create(@RequestBody Channel channel) {
        return channelService.create(channel);
    }

    @PutMapping("/{id}")
    public Channel update(@PathVariable Integer id, @RequestBody Channel channel) {
        return channelService.update(id, channel);
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> delete(@PathVariable Integer id) {
        channelService.delete(id);
        return Map.of("success", true);
    }
}
