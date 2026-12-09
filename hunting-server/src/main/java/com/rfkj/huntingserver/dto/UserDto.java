package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.User;

/**
 * 用户列表 DTO：只暴露列表需要的字段，不含 password。
 */
public record UserDto(Integer id,
                      String username,
                      String email,
                      String phone,
                      Boolean enabled) {

    public static UserDto of(User user) {
        return new UserDto(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getPhone(),
                Boolean.TRUE.equals(user.getEnabled())
        );
    }
}
