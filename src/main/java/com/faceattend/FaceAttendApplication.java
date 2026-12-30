package com.faceattend;

import com.faceattend.config.RenderDatabaseUrlEnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FaceAttendApplication {

  public static void main(String[] args) {
    SpringApplication application = new SpringApplication(FaceAttendApplication.class);
    application.addInitializers(
        context -> RenderDatabaseUrlEnvironmentPostProcessor.applyEnvironment(
            context.getEnvironment()));
    application.run(args);
  }
}
