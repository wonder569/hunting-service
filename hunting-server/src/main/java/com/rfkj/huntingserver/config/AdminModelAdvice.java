package com.rfkj.huntingserver.config;

import com.rfkj.huntingserver.controller.AdminController;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(assignableTypes = AdminController.class)
public class AdminModelAdvice {

    @ModelAttribute("currentUser")
    public String currentUser(Authentication authentication) {
        return authentication == null ? "" : authentication.getName();
    }
}
