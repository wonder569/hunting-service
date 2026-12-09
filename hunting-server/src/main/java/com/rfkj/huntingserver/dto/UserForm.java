package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.User;

/**
 * 用户新增/编辑表单 DTO。
 * password 在编辑回显时始终为 null，留空表示不修改密码。
 */
public record UserForm(Integer id,
                       String username,
                       String password,
                       String email,
                       String phone,
                       Boolean enabled) {

    public static UserForm of(User user) {
        return new UserForm(user.getId(), user.getUsername(), null,
                user.getEmail(), user.getPhone(),
                Boolean.TRUE.equals(user.getEnabled()));
    }
}
