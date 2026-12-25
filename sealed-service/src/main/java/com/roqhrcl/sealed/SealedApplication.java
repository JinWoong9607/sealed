package com.roqhrcl.sealed;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import com.roqhrcl.common.kafka.SealedTopics;
import com.roqhrcl.common.security.ApiSecurity;

@SpringBootApplication
@Import({SealedTopics.class, ApiSecurity.class})
public class SealedApplication {

	public static void main(String[] args) {
		SpringApplication.run(SealedApplication.class, args);
	}

}
