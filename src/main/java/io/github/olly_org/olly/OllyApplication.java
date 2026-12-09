package io.github.olly_org.olly;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@ConfigurationPropertiesScan
@EnableScheduling
@SpringBootApplication
public class OllyApplication {

  public static void main(String[] args) {
    SpringApplication.run(OllyApplication.class, args);
  }
}
