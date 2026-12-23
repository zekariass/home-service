package com.homeservice.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * The home-service API: a modular monolith (Design §2.3, §15.2). Each direct sub-package is one
 * application module; {@code ModularityTests} checks the boundaries between them.
 */
@SpringBootApplication
@Modulithic(sharedModules = "shared")
public class HomeServiceApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(HomeServiceApiApplication.class, args);
	}

}
