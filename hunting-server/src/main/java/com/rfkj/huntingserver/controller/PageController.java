package com.rfkj.huntingserver.controller;


import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {

    @GetMapping("/home")
    public String getIndex(){
        return "index";
    }

    @GetMapping("/login")
    public String login() {
        return "login";
    }
}
