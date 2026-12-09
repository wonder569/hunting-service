package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.dto.UserForm;
import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.repo.UserRepo;
import com.rfkj.huntingserver.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@Transactional
public class UserCrudService {

    private final UserRepo userRepo;

    @Transactional(readOnly = true)
    public UserForm detail(Integer id) {
        return UserForm.of(findById(id));
    }

    public UserForm create(UserForm form) {
        String username = CrudValidation.requireText(form.username(), "用户名");
        String password = CrudValidation.requireText(form.password(), "密码");
        if (userRepo.existsByUsername(username)) {
            throw ApiException.conflict("用户名已存在：" + username);
        }
        User user = new User();
        apply(user, form, username, password, true);
        return UserForm.of(userRepo.save(user));
    }

    public UserForm update(Integer id, UserForm form) {
        User user = findById(id);
        String username = CrudValidation.requireText(form.username(), "用户名");
        if (userRepo.existsByUsernameAndIdNot(username, id)) {
            throw ApiException.conflict("用户名已存在：" + username);
        }
        String password = StringUtils.hasText(form.password()) ? form.password().trim() : null;
        apply(user, form, username, password, false);
        return UserForm.of(userRepo.save(user));
    }

    public void delete(Integer id) {
        User user = findById(id);
        userRepo.delete(user);
    }

    private User findById(Integer id) {
        return userRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("用户不存在，可能已被删除"));
    }

    private void apply(User user, UserForm form, String username, String password, boolean creating) {
        user.setUsername(username);
        if (password != null) {
            user.setPassword(password);
        } else if (creating) {
            throw ApiException.badRequest("密码不能为空");
        }
        user.setEmail(CrudValidation.normalize(form.email()));
        user.setPhone(CrudValidation.normalize(form.phone()));
        user.setEnabled(form.enabled() == null || form.enabled());
    }
}
