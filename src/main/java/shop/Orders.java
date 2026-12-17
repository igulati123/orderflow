package shop;

import static org.springframework.http.HttpStatus.*;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.*;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class Orders {

  private final JdbcTemplate db;
  private final Catalog catalog;
  private final MeterRegistry metrics;

  Orders(JdbcTemplate db, Catalog catalog, MeterRegistry metrics) {
    this.db = db;
    this.catalog = catalog;
    this.metrics = metrics;
  }

  enum Mode {
    SUCCESS,
    FAIL,
    DELAY,
    DUPLICATE,
    RETRY,
    DEAD,
  }

  record Line(long product, String name, int cents, int qty, int stock) {
    long subtotal() {
      return (long) cents * qty;
    }

    void validate() {
      if (qty < 1 || qty > stock) throw new ResponseStatusException(
        CONFLICT,
        "Insufficient stock for " + name
      );
    }
  }

  static long buyer(Authentication a) {
    return Long.parseLong(a.getName());
  }

  private void lock(long user) {
    db.queryForObject(
      "select id from accounts where id=? for update",
      Long.class,
      user
    );
  }

  private List<Line> items(long user, boolean reserve) {
    return db.query(
      "select p.id,p.name,cents,qty,stock from cart c join products p on p.id=c.product where buyer=? order by p.id" +
        (reserve ? " for update of p" : ""),
      (r, i) ->
        new Line(
          r.getLong(1),
          r.getString(2),
          r.getInt(3),
          r.getInt(4),
          r.getInt(5)
        ),
      user
    );
  }

  @GetMapping("/api/cart")
  public Map<String, Object> cart(Authentication auth) {
    var lines = items(buyer(auth), false);
    return Map.of(
      "items",
      lines,
      "total",
      lines.stream().mapToLong(Line::subtotal).sum()
    );
  }

  @Transactional
  @PutMapping("/api/cart/{id}")
  public void quantity(
    Authentication auth,
    @PathVariable long id,
    @RequestParam int qty
  ) {
    long user = buyer(auth);
    lock(user);
    if (qty == 0) {
      db.update("delete from cart where buyer=? and product=?", user, id);
      return;
    }
    if (qty < 1 || qty > 99) throw new ResponseStatusException(
      BAD_REQUEST,
      "Quantity must be 0 to 99"
    );
    if (
      (int) catalog.product(id).get("stock") < qty
    ) throw new ResponseStatusException(CONFLICT, "Insufficient stock");
    db.update(
      "insert into cart values(?,?,?) on conflict(buyer,product) do update set qty=excluded.qty",
      user,
      id,
      qty
    );
  }

  @Transactional
  @PostMapping("/api/orders")
  public Long checkout(
    Authentication auth,
    @RequestHeader("Idempotency-Key") UUID key,
    @RequestParam Mode mode
  ) {
    long user = buyer(auth);
    lock(user);
    var previous = db.queryForList(
      "select id,mode from orders where buyer=? and request=?",
      user,
      key
    );
    if (!previous.isEmpty()) {
      if (
        !previous.getFirst().get("mode").equals(mode.name())
      ) throw new ResponseStatusException(
        CONFLICT,
        "Key already used with another payment mode"
      );
      return (Long) previous.getFirst().get("id");
    }
    var lines = items(user, true);
    if (lines.isEmpty()) throw new ResponseStatusException(
      CONFLICT,
      "Cart is empty"
    );
    Long id = db.queryForObject(
      "insert into orders(buyer,request,mode) values(?,?,?) returning id",
      Long.class,
      user,
      key,
      mode.name()
    );
    for (Line line : lines) {
      if (line.qty > line.stock) metrics.counter("stock.conflict").increment();
      line.validate();
      db.update(
        "update products set stock=stock-? where id=?",
        line.qty,
        line.product
      );
      db.update(
        "insert into lines values(?,?,?,?,?)",
        id,
        line.product,
        line.name,
        line.cents,
        line.qty
      );
    }
    db.update("delete from cart where buyer=?", user);
    db.update(
      "insert into outbox values(?,clock_timestamp()+make_interval(secs=>?),?)",
      id,
      mode == Mode.DELAY ? 20 : 0,
      UUID.fromString(MDC.get("trace"))
    );
    catalog.invalidate();
    return id;
  }

  static final String SUMMARY =
    "select o.id,o.status,o.created,o.mode,(select sum(cents::bigint*qty) from lines where purchase=o.id) as total from orders o ";

  @GetMapping("/api/orders")
  public Object history(
    Authentication auth,
    @RequestParam(defaultValue = "0") int page
  ) {
    return db.queryForList(
      SUMMARY + "where buyer=? order by id desc limit 20 offset ?",
      buyer(auth),
      offset(page)
    );
  }

  int offset(int page) {
    if (page < 0 || page > 100000) throw new ResponseStatusException(
      BAD_REQUEST,
      "Invalid page"
    );
    return page * 20;
  }

  @GetMapping("/api/orders/{id}")
  public Object detail(Authentication auth, @PathVariable long id) {
    var row = db
      .queryForList(SUMMARY + "where buyer=? and id=?", buyer(auth), id)
      .stream()
      .findFirst()
      .orElseThrow(() ->
        new ResponseStatusException(NOT_FOUND, "Order not found")
      );
    row.put(
      "items",
      db.queryForList(
        "select * from lines where purchase=? order by product",
        id
      )
    );
    return row;
  }

  @Transactional
  @PostMapping("/api/orders/{id}/cancel")
  public void cancel(Authentication auth, @PathVariable long id) {
    if (
      db.update(
        "update orders set status='CANCELLED' where id=? and buyer=? and status='PENDING'",
        id,
        buyer(auth)
      ) != 1
    ) throw new ResponseStatusException(CONFLICT, "Cannot cancel this order");
    release(id);
  }

  void release(long id) {
    db.queryForList(
      "select product,qty from lines where purchase=? order by product",
      id
    ).forEach(l ->
      db.update(
        "update products set stock=stock+? where id=?",
        l.get("qty"),
        l.get("product")
      )
    );
    catalog.invalidate();
  }

  @GetMapping("/api/admin/orders")
  public Object dashboard(@RequestParam(defaultValue = "0") int page) {
    return Map.of(
      "orders",
      db.queryForList(
        SUMMARY + "order by id desc limit 20 offset ?",
        offset(page)
      ),
      "stats",
      db.queryForMap(
        "select count(*) as purchases,count(*) filter(where status='PENDING') as pending,count(*) filter(where status='PAID') as ready,count(*) filter(where status='FAILED') as failed from orders"
      )
    );
  }

  @PostMapping("/api/admin/orders/{id}")
  public void advance(@PathVariable long id, @RequestParam String status) {
    String expected = switch (status) {
      case "SHIPPED" -> "PAID";
      case "DELIVERED" -> "SHIPPED";
      default -> throw new ResponseStatusException(
        BAD_REQUEST,
        "Unsupported status"
      );
    };
    if (
      db.update(
        "update orders set status=? where id=? and status=?",
        status,
        id,
        expected
      ) != 1
    ) throw new ResponseStatusException(CONFLICT, "Invalid transition");
  }
}
