package io.github.susshruthpothula.pulsevigil;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PulsevigilApplication {

	public static void main(String[] args) {
		SpringApplication.run(PulsevigilApplication.class, args);
	}

}
