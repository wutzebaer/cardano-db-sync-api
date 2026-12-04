package de.peterspace.cardanodbsyncapi;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.servers.Server;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.server.servlet.context.ServletComponentScan;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableCaching
@ServletComponentScan
@EnableScheduling
// the address the API is reached at from outside, when a proxy serves it somewhere else than its
// own path
@OpenAPIDefinition(servers = {@Server(url = "${api.public-url:${server.servlet.context-path}}")})
public class CardanoDbSyncApiApplication {

  public static void main(String[] args) {
    SpringApplication.run(CardanoDbSyncApiApplication.class, args);
  }
}
