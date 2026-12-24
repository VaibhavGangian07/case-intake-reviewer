package com.caseintake;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the backend.
 *
 * <p>Checkpoint 0 only starts a plain Spring Boot application. The {@code serve} and
 * {@code pipeline} subcommands, each with its own application context, arrive in later
 * checkpoints.
 */
@SpringBootApplication
public class CaseIntakeApplication {

    public static void main(String[] args) {
        SpringApplication.run(CaseIntakeApplication.class, args);
    }
}
