package com.roqhrcl.sealed;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.context.annotation.Import(com.roqhrcl.common.kafka.SealedTopics.class)
public class SealedApplication {

	public static void main(String[] args) {
		SpringApplication.run(SealedApplication.class, args);
	}

}
