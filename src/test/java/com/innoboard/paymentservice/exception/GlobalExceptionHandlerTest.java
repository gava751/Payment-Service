package com.innoboard.paymentservice.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GlobalExceptionHandler handlers not covered by API tests")
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private MockHttpServletRequest request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(uri);
        return request;
    }

    @Test
    @DisplayName("ResponseStatusException keeps its status and reason")
    void responseStatusExceptionKeepsStatus() {
        ResponseEntity<ErrorResponse> response = handler.handleResponseStatus(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bad request"), request("/api/payments"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().message()).isEqualTo("Bad request");
        assertThat(response.getBody().path()).isEqualTo("/api/payments");
    }

    @Test
    @DisplayName("unknown resource maps to neutral 404")
    void noResourceMapsTo404() {
        ResponseEntity<ErrorResponse> response = handler.handleNoResource(
                new NoResourceFoundException(org.springframework.http.HttpMethod.GET, "/unknown", ""),
                request("/unknown"));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody().message()).isEqualTo("No such resource");
    }

    @Test
    @DisplayName("unsupported media type maps to 415")
    void mediaTypeNotSupportedMapsTo415() {
        ResponseEntity<ErrorResponse> response = handler.handleMediaTypeNotSupported(
                new HttpMediaTypeNotSupportedException("x"), request("/api/payments"));

        assertThat(response.getStatusCode().value()).isEqualTo(415);
    }

    @Test
    @DisplayName("unexpected exception maps to 500")
    void unexpectedExceptionMapsTo500() {
        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(
                new IllegalStateException("boom"), request("/api/payments"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().message()).isEqualTo("Internal server error");
    }

    @Test
    @DisplayName("domain exceptions map to their codes")
    void domainExceptionsMapToTheirCodes() {
        assertThat(handler.handlePaymentNotFound(new PaymentNotFoundException("p1"), request("/r"))
                .getStatusCode().value()).isEqualTo(404);
        assertThat(handler.handleAccessDenied(
                new org.springframework.security.access.AccessDeniedException("x"), request("/r"))
                .getStatusCode().value()).isEqualTo(403);
        assertThat(handler.handleInvalidDateRange(new InvalidDateRangeException("x"), request("/r"))
                .getStatusCode().value()).isEqualTo(400);
    }
}
