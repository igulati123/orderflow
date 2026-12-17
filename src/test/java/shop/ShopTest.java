package shop;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

class ShopTest {

  @Test
  void calculatesInCentsWithoutOverflow() {
    assertEquals(
      3000000000L,
      new Orders.Line(1, "kit", 100000000, 30, 30).subtotal()
    );
  }

  @Test
  void stockBoundary() {
    assertDoesNotThrow(new Orders.Line(1, "kit", 100, 2, 2)::validate);
    assertThrows(
      ResponseStatusException.class,
      new Orders.Line(1, "kit", 100, 2, 1)::validate
    );
  }

  @Test
  void retryOnlyTemporaryFailures() {
    assertThrows(IllegalStateException.class, () ->
      Processor.simulate("RETRY", 0)
    );
    assertTrue(Processor.simulate("RETRY", 1));
    assertFalse(Processor.simulate("FAIL", 0));
    assertThrows(IllegalStateException.class, () ->
      Processor.simulate("DEAD", 2)
    );
  }

  @Test
  void identityIsCaseInsensitive() {
    assertEquals(
      "user@test.org",
      new Shop.Credentials("User@Test.ORG", "").normalized()
    );
  }

  @Test
  void invalidTransitionNeverWrites() {
    var db = mock(JdbcTemplate.class);
    var service = new Orders(db, null, null);
    assertThrows(ResponseStatusException.class, () ->
      service.advance(1, "PAID")
    );
    verifyNoInteractions(db);
    assertThrows(ResponseStatusException.class, () ->
      service.advance(1, "SHIPPED")
    );
  }
}
