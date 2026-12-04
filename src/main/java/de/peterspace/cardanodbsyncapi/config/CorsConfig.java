package de.peterspace.cardanodbsyncapi.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Lets pages of the listed sites call the API from a browser. */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

  @Value("${api.cors-origins}")
  private String[] origins;

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    registry.addMapping("/**").allowedOrigins(origins).allowedMethods("GET", "POST").maxAge(86400);
  }
}
