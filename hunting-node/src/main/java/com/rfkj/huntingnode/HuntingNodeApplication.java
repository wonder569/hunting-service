package com.rfkj.huntingnode;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class HuntingNodeApplication {

    public static void main(String[] args) {

        SpringApplication.run(HuntingNodeApplication.class, args);
    }

}
