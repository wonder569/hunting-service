package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.service.AccountService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/accounts")
public class AccountController extends AbstractCrudController<Account> {
    public AccountController(AccountService service) {
        super(service);
    }
}
