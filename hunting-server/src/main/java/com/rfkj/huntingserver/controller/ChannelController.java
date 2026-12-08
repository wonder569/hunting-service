package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.service.ChannelService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/channels")
public class ChannelController extends AbstractCrudController<Channel> {
    public ChannelController(ChannelService service) {
        super(service);
    }
}
