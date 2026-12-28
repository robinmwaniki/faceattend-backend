package com.faceattend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FaceAttendApplication {

  public static void main(String[] args) {
    SpringApplication.run(FaceAttendApplication.class, args);
  }
}
