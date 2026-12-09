package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.ChannelForm;
import com.rfkj.huntingserver.dto.OptionDto;
import com.rfkj.huntingserver.service.crud.ChannelCrudService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin/api/channels")
@RequiredArgsConstructor
public class ChannelCommandApiController {

    private final ChannelCrudService channelCrudService;

    @GetMapping("/options")
    public List<OptionDto> options() {
        return channelCrudService.options();
    }

    @GetMapping("/{id}")
    public ChannelForm detail(@PathVariable Integer id) {
        return channelCrudService.detail(id);
    }

    @PostMapping
    public ChannelForm create(@RequestBody ChannelForm form) {
        return channelCrudService.create(form);
    }

    @PutMapping("/{id}")
    public ChannelForm update(@PathVariable Integer id, @RequestBody ChannelForm form) {
        return channelCrudService.update(id, form);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Boolean>> delete(@PathVariable Integer id) {
        channelCrudService.delete(id);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
