package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.service.UserService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/users")
public class UserController extends AbstractCrudController<User> {
    public UserController(UserService service) {
        super(service);
    }
}
