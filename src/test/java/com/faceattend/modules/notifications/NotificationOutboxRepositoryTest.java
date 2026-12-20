package com.faceattend.modules.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class NotificationOutboxRepositoryTest {
  @Test
  void retryDelayUsesBoundedExponentialBackoff() {
    NotificationOutboxRepository repository =
        new NotificationOutboxRepository(
            org.mockito.Mockito.mock(JdbcTemplate.class), 30, 3600, 300);

    assertThat(repository.retryDelaySeconds(1)).isEqualTo(30);
    assertThat(repository.retryDelaySeconds(2)).isEqualTo(60);
    assertThat(repository.retryDelaySeconds(3)).isEqualTo(120);
    assertThat(repository.retryDelaySeconds(4)).isEqualTo(240);
    assertThat(repository.retryDelaySeconds(5)).isEqualTo(480);
    assertThat(repository.retryDelaySeconds(20)).isEqualTo(3600);
  }

  @Test
  void retryDelayNeverExceedsConfiguredMaximum() {
    NotificationOutboxRepository repository =
        new NotificationOutboxRepository(
            org.mockito.Mockito.mock(JdbcTemplate.class), 45, 120, 300);

    assertThat(repository.retryDelaySeconds(1)).isEqualTo(45);
    assertThat(repository.retryDelaySeconds(2)).isEqualTo(90);
    assertThat(repository.retryDelaySeconds(3)).isEqualTo(120);
    assertThat(repository.retryDelaySeconds(10)).isEqualTo(120);
  }
}
