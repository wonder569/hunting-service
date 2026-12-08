package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.PageResponse;
import com.rfkj.huntingserver.entity.PlayBook;
import com.rfkj.huntingserver.service.PlayBookService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/playbooks")
public class PlayBookController extends AbstractCrudController<PlayBook> {
    private final PlayBookService service;

    public PlayBookController(PlayBookService service) {
        super(service);
        this.service = service;
    }

    @GetMapping("/channel/{channelId}")
    public PageResponse<PlayBook> findByChannel(
            @PathVariable Integer channelId,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10") int pageSize,
            @RequestParam(name = "keyword", required = false) String keyword) {
        if (page < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page 必须大于等于 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "pageSize 必须在 1 到 100 之间");
        }
        return service.findPageByChannel(page, pageSize, keyword, channelId);
    }
}
