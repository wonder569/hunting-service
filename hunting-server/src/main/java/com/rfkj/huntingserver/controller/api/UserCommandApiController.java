package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.UserForm;
import com.rfkj.huntingserver.service.crud.UserCrudService;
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

import java.util.Map;

@RestController
@RequestMapping("/admin/api/users")
@RequiredArgsConstructor
public class UserCommandApiController {

    private final UserCrudService userCrudService;

    @GetMapping("/{id}")
    public UserForm detail(@PathVariable Integer id) {
        return userCrudService.detail(id);
    }

    @PostMapping
    public UserForm create(@RequestBody UserForm form) {
        return userCrudService.create(form);
    }

    @PutMapping("/{id}")
    public UserForm update(@PathVariable Integer id, @RequestBody UserForm form) {
        return userCrudService.update(id, form);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Boolean>> delete(@PathVariable Integer id) {
        userCrudService.delete(id);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
