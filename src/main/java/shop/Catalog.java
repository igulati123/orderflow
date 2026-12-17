package shop;

import static org.springframework.http.HttpStatus.*;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Duration;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class Catalog {

  private final JdbcTemplate db;
  private final StringRedisTemplate redis;
  private final MeterRegistry metrics;

  Catalog(JdbcTemplate db, StringRedisTemplate redis, MeterRegistry metrics) {
    this.db = db;
    this.redis = redis;
    this.metrics = metrics;
  }

  static final String KEY = "catalog";

  // Cache one bounded demo catalog. Stock decisions always read locked database rows.
  @GetMapping(value = "/api/products", produces = "application/json")
  public String list(
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "") String category,
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "new") String sort,
    @RequestParam(defaultValue = "false") boolean bypass
  ) {
    String order = switch (sort) {
      case "low" -> "cents,id";
      case "high" -> "cents desc,id";
      case "new" -> "id desc";
      case "first" -> "id";
      default -> throw new ResponseStatusException(BAD_REQUEST, "Unknown sort");
    };
    if (
      page < 0 || page > 100000 || q.length() > 100 || category.length() > 60
    ) throw new ResponseStatusException(BAD_REQUEST, "Invalid filter");
    boolean cache =
      !bypass &&
      q.isEmpty() &&
      category.isEmpty() &&
      page == 0 &&
      sort.equals("new");
    String version = null;
    if (cache) try {
      version = Objects.toString(redis.opsForValue().get(KEY), "0");
      String value = redis.opsForValue().get(KEY + ":" + version);
      if (value != null) {
        metrics.counter("catalog.hit").increment();
        return value;
      }
    } catch (DataAccessException ignored) {
      metrics.counter("catalog.unavailable").increment();
      version = null;
    }
    String json = db.queryForObject(
      "with filtered as (select * from products where strpos(lower(name),lower(?))>0 and (?='' or category=?)) select json_build_object('items',coalesce((select json_agg(p) from (select * from filtered order by " +
        order +
        " limit 6 offset ?) p),'[]'::json),'total',(select count(*) from filtered),'categories',(select json_agg(distinct category order by category) from products))::text",
      String.class,
      q,
      category,
      category,
      page * 6
    );
    if (version != null) try {
      redis
        .opsForValue()
        .set(KEY + ":" + version, json, Duration.ofSeconds(30));
    } catch (DataAccessException ignored) {
      metrics.counter("catalog.unavailable").increment();
    }
    return json;
  }

  void invalidate() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          public void afterCommit() {
            expire();
          }
        }
      );
    } else expire();
  }

  private void expire() {
    try {
      redis.opsForValue().increment(KEY);
    } catch (DataAccessException ignored) {
      metrics.counter("catalog.unavailable").increment();
    }
  }

  @GetMapping("/api/products/{id}")
  public Map<String, Object> product(@PathVariable long id) {
    return db
      .queryForList("select * from products where id=?", id)
      .stream()
      .findFirst()
      .orElseThrow(() ->
        new ResponseStatusException(NOT_FOUND, "Unknown item")
      );
  }

  record Item(
    @NotBlank @Size(max = 80) String name,
    @NotBlank @Size(max = 60) String category,
    @NotBlank @Size(max = 500) String description,
    @Min(1) @Max(10000000) int cents,
    @Min(0) @Max(1000000) int stock
  ) {}

  @PostMapping("/api/admin/products")
  public Long add(@Valid @RequestBody Item p) {
    Long id = db.queryForObject(
      "insert into products(name,category,description,cents,stock) values(?,?,?,?,?) returning id",
      Long.class,
      p.name,
      p.category,
      p.description,
      p.cents,
      p.stock
    );
    invalidate();
    return id;
  }

  @PutMapping("/api/admin/products/{id}")
  public void edit(
    @PathVariable long id,
    @Valid @RequestBody Item p,
    @RequestParam int expectedStock
  ) {
    if (
      db.update(
        "update products set name=?,category=?,description=?,cents=?,stock=? where id=? and stock=?",
        p.name,
        p.category,
        p.description,
        p.cents,
        p.stock,
        id,
        expectedStock
      ) == 0
    ) throw new ResponseStatusException(
      CONFLICT,
      "Stock changed. Refresh and try again."
    );
    invalidate();
  }
}
