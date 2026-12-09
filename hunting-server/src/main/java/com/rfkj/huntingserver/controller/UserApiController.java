package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.repo.UserRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/users")
@RequiredArgsConstructor
public class UserApiController {

    private final UserRepo userRepo;

    @PostMapping("/{id}/toggle")
    public ResponseEntity<?> toggle(@PathVariable Integer id) {
        return userRepo.findById(id)
                .<ResponseEntity<?>>map(user -> {
                    user.setEnabled(!Boolean.TRUE.equals(user.getEnabled()));
                    userRepo.save(user);
                    return ResponseEntity.ok(Map.of("enabled", user.getEnabled()));
                })
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of("message", "用户不存在")));
    }
}
