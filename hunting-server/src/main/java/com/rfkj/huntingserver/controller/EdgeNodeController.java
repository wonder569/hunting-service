package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.service.EdgeNodeService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/edge-nodes")
public class EdgeNodeController extends AbstractCrudController<EdgeNode> {
    public EdgeNodeController(EdgeNodeService service) {
        super(service);
    }
}
