package com.roqhrcl.notification;

import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.context.annotation.Import(com.roqhrcl.common.kafka.SealedTopics.class)
public class NotificationApplication {
    public static void main(String[] args) {
        org.springframework.boot.SpringApplication.run(NotificationApplication.class, args);
    }
}
