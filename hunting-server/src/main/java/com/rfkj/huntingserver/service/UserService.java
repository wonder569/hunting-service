package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.repo.UserRepo;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserService extends AbstractCrudService<User> {
    private final UserRepo userRepo;

    public UserService(UserRepo userRepo) {
        super(userRepo, userRepo, User.class, User::setId, "id", "username", "email", "phone", "enabled");
        this.userRepo = userRepo;
    }

    @Override
    @Transactional
    public User create(User user) {
        validate(user, null);
        if (user.getPassword() == null || user.getPassword().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码不能为空");
        }
        return super.create(user);
    }

    @Override
    @Transactional
    public User update(Integer id, User user) {
        validate(user, id);
        return super.update(id, user);
    }

    @Override
    protected User merge(User current, User replacement) {
        if (replacement.getPassword() == null || replacement.getPassword().isBlank()) {
            replacement.setPassword(current.getPassword());
        }
        return replacement;
    }

    private void validate(User user, Integer id) {
        if (user.getUsername() == null || user.getUsername().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "用户名不能为空");
        }
        boolean duplicate = id == null
                ? userRepo.existsByUsername(user.getUsername())
                : userRepo.existsByUsernameAndIdNot(user.getUsername(), id);
        if (duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已存在");
        }
    }
}
