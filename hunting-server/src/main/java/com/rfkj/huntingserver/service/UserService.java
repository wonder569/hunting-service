package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.repo.UserRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 后台用户维护。演示环境使用 NoOpPasswordEncoder（见 SecurityConfig），
 * 密码目前按原值保存；正式上线前需改为加密保存，并做历史数据迁移。
 */
@Service
public class UserService {

    private final UserRepo userRepo;

    public UserService(UserRepo userRepo) {
        this.userRepo = userRepo;
    }

    @Transactional(readOnly = true)
    public PageResult<User> page(Map<String, String> params) {
        String username = PageSupport.text(params, "username");
        String email = PageSupport.text(params, "email");
        Specification<User> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("username"), username);
            PageSupport.addLike(cb, predicates, root.get("email"), email);
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        return PageSupport.pageResult(userRepo.findAll(spec, PageSupport.pageRequest(params)));
    }

    @Transactional(readOnly = true)
    public User findById(Integer id) {
        return userRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("用户不存在，可能已被删除"));
    }

    @Transactional
    public User create(User input) {
        validate(input, true);
        String username = input.getUsername().trim();
        if (userRepo.existsByUsername(username)) {
            throw ApiException.conflict("用户名已存在：" + username);
        }
        User user = new User();
        user.setUsername(username);
        user.setPassword(input.getPassword());
        user.setEmail(input.getEmail());
        user.setPhone(input.getPhone());
        user.setEnabled(input.getEnabled() == null ? Boolean.TRUE : input.getEnabled());
        return userRepo.save(user);
    }

    @Transactional
    public User update(Integer id, User input) {
        User existing = findById(id);
        validate(input, false);
        String username = input.getUsername().trim();
        if (userRepo.existsByUsernameAndIdNot(username, id)) {
            throw ApiException.conflict("用户名已存在：" + username);
        }
        existing.setUsername(username);
        existing.setEmail(input.getEmail());
        existing.setPhone(input.getPhone());
        if (input.getEnabled() != null) {
            existing.setEnabled(input.getEnabled());
        }
        if (input.getPassword() != null && !input.getPassword().isBlank()) {
            existing.setPassword(input.getPassword());
        }
        return userRepo.save(existing);
    }

    @Transactional
    public void delete(Integer id) {
        User existing = findById(id);
        userRepo.delete(existing);
    }

    private void validate(User input, boolean creating) {
        if (input == null) {
            throw ApiException.badRequest("用户信息不能为空");
        }
        String username = input.getUsername() == null ? "" : input.getUsername().trim();
        if (username.isEmpty()) {
            throw ApiException.badRequest("用户名不能为空");
        }
        if (username.length() > 120) {
            throw ApiException.badRequest("用户名不能超过 120 个字符");
        }
        if (creating && (input.getPassword() == null || input.getPassword().isBlank())) {
            throw ApiException.badRequest("新建用户必须填写密码");
        }
    }
}
