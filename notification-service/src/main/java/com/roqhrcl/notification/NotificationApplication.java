package com.roqhrcl.notification;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import com.roqhrcl.common.kafka.SealedTopics;
import com.roqhrcl.common.security.ApiSecurity;

@SpringBootApplication
@Import({SealedTopics.class, ApiSecurity.class})
public class NotificationApplication {
    public static void main(String[] args) {
        org.springframework.boot.SpringApplication.run(NotificationApplication.class, args);
    }
}
