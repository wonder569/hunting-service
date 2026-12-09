package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.AccountForm;
import com.rfkj.huntingserver.service.crud.AccountCrudService;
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
@RequestMapping("/admin/api/accounts")
@RequiredArgsConstructor
public class AccountCommandApiController {

    private final AccountCrudService accountCrudService;

    @GetMapping("/{id}")
    public AccountForm detail(@PathVariable Integer id) {
        return accountCrudService.detail(id);
    }

    @PostMapping
    public AccountForm create(@RequestBody AccountForm form) {
        return accountCrudService.create(form);
    }

    @PutMapping("/{id}")
    public AccountForm update(@PathVariable Integer id, @RequestBody AccountForm form) {
        return accountCrudService.update(id, form);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Boolean>> delete(@PathVariable Integer id) {
        accountCrudService.delete(id);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
