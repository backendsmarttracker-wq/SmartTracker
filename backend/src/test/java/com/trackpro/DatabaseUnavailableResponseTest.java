package com.trackpro;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.CannotCreateTransactionException;

class DatabaseUnavailableResponseTest {
  @Test
  void unavailableDatabaseIsReportedAsRetryableWithoutLeakingDetails() {
    var request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
    var response =
        new GlobalExceptionHandler()
            .databaseUnavailable(
                new CannotCreateTransactionException("internal database connection details"),
                request);
    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(response.getBody().message())
        .contains("temporarily unavailable")
        .doesNotContain("internal");
  }
}
