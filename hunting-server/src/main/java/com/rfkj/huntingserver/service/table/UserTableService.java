package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.UserDto;
import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.repo.UserRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 用户列表数据源。
 */
@Service
@RequiredArgsConstructor
public class UserTableService extends AbstractTableService<User, Integer, UserRepo, UserDto> {

    private final UserRepo userRepo;

    @Override
    protected UserRepo repository() {
        return userRepo;
    }

    @Override
    protected List<String> searchFields() {
        return List.of("username", "email", "phone");
    }

    @Override
    protected Map<String, String> sortableFields() {
        return Map.of(
                "id", "id",
                "username", "username",
                "email", "email",
                "phone", "phone",
                "enabled", "enabled"
        );
    }

    @Override
    protected Map<String, String> filterFields() {
        return Map.of(
                "username", "username",
                "email", "email",
                "phone", "phone",
                "enabled", "enabled"
        );
    }

    @Override
    protected Function<User, UserDto> mapper() {
        return UserDto::of;
    }
}
