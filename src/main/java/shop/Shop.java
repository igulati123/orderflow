package shop;

import static org.springframework.http.HttpStatus.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
@EnableScheduling
@RestController
public class Shop {

  public static void main(String[] args) {
    SpringApplication.run(Shop.class, args);
  }

  private final JdbcTemplate db;
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
  private final byte[] key;

  Shop(JdbcTemplate db, @Value("${JWT_KEY}") String secret) {
    this.db = db;
    key = Base64.getDecoder().decode(secret);
    if (key.length != 32) throw new IllegalArgumentException(
      "Use a 256-bit signing key"
    );
  }

  @Bean
  SecurityFilterChain chain(HttpSecurity http) throws Exception {
    var decoder = NimbusJwtDecoder.withSecretKey(
      new SecretKeySpec(key, "HmacSHA256")
    ).build();
    return http
      .csrf(c -> c.disable())
      .sessionManagement(s ->
        s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
      )
      .authorizeHttpRequests(a ->
        a
          .requestMatchers("/api/admin/**")
          .hasAuthority("SCOPE_admin")
          .requestMatchers(
            "/api/login",
            "/api/register",
            "/api/products",
            "/api/products/**",
            "/error",
            "/actuator/health",
            "/actuator/prometheus",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/v3/api-docs/**"
          )
          .permitAll()
          .anyRequest()
          .authenticated()
      )
      .oauth2ResourceServer(o -> o.jwt(j -> j.decoder(decoder)))
      .build();
  }

  @Bean
  ApplicationRunner seed(
    @Value("${ADMIN_KEY}") String pass,
    @Value("${CUSTOMER_KEY}") String customer
  ) {
    return args -> {
      db.update(
        "insert into accounts(email,hash,admin) values(?,?,true) on conflict do nothing",
        "admin@shop.test",
        encoder.encode(pass)
      );
      db.update(
        "insert into accounts(email,hash) values(?,?) on conflict do nothing",
        "customer@shop.test",
        encoder.encode(customer)
      );
    };
  }

  record Credentials(
    @NotBlank @Email @Size(max = 150) String email,
    @NotNull @Size(min = 10, max = 72) String password
  ) {
    String normalized() {
      return email.strip().toLowerCase(Locale.ROOT);
    }
  }

  @PostMapping("/api/register")
  public void register(@Valid @RequestBody Credentials input) {
    if (
      input
        .password()
        .getBytes(java.nio.charset.StandardCharsets.UTF_8)
        .length > 72
    ) throw new ResponseStatusException(
      BAD_REQUEST,
      "Password exceeds 72 bytes"
    );
    if (
      db.update(
        "insert into accounts(email,hash) values(?,?) on conflict do nothing",
        input.normalized(),
        encoder.encode(input.password())
      ) == 0
    ) throw new ResponseStatusException(CONFLICT, "Email already registered");
  }

  @PostMapping("/api/login")
  public Map<String, Object> login(
    @Valid @RequestBody Credentials input
  ) throws JOSEException {
    var rows = db.queryForList(
      "select * from accounts where email=?",
      input.normalized()
    );
    if (
      rows.isEmpty() ||
      !encoder.matches(input.password(), (String) rows.getFirst().get("hash"))
    ) throw new ResponseStatusException(UNAUTHORIZED, "Invalid credentials");
    var row = rows.getFirst();
    boolean admin = (boolean) row.get("admin");
    var jwt = new SignedJWT(
      new JWSHeader(JWSAlgorithm.HS256),
      new JWTClaimsSet.Builder()
        .subject(row.get("id").toString())
        .claim("scope", admin ? "admin" : "customer")
        .expirationTime(Date.from(Instant.now().plusSeconds(3600)))
        .build()
    );
    jwt.sign(new MACSigner(key));
    return Map.of("token", jwt.serialize(), "admin", admin);
  }

  @Bean
  OncePerRequestFilter correlation() {
    return new OncePerRequestFilter() {
      protected void doFilterInternal(
        HttpServletRequest req,
        HttpServletResponse res,
        FilterChain chain
      ) throws IOException, ServletException {
        String trace = UUID.randomUUID().toString();
        res.setHeader("X-Request-ID", trace);
        try (var ignored = MDC.putCloseable("trace", trace)) {
          chain.doFilter(req, res);
        }
      }
    };
  }
}
