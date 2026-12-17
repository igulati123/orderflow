package shop;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.slf4j.*;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.retry.support.RetrySynchronizationManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Configuration
class Messaging {

  @Bean
  Queue payments() {
    return QueueBuilder.durable("payments")
      .deadLetterExchange("")
      .deadLetterRoutingKey("payments.dead")
      .build();
  }

  @Bean
  Queue dead() {
    return QueueBuilder.durable("payments.dead").build();
  }
}

@Component
@Profile("!worker")
class Relay {

  private final JdbcTemplate db;
  private final RabbitTemplate rabbit;

  Relay(JdbcTemplate db, RabbitTemplate rabbit) {
    this.db = db;
    this.rabbit = rabbit;
  }

  @Scheduled(fixedDelay = 300, initialDelay = 2000)
  @Transactional
  public void publish() {
    for (var event : db.queryForList(
      "select purchase,trace,mode from outbox join orders on purchase=id where due<=now() order by due limit 20 for update of outbox skip locked"
    )) {
      String body = event.get("purchase") + ":" + event.get("trace");
      rabbit.invoke(ops -> {
        ops.convertAndSend("payments", body);
        if (event.get("mode").equals("DUPLICATE")) ops.convertAndSend(
          "payments",
          body
        );
        ops.waitForConfirmsOrDie(3000);
        return true;
      });
      db.update("delete from outbox where purchase=?", event.get("purchase"));
    }
  }
}

@Component
@Profile("worker")
class Processor {

  private final JdbcTemplate db;
  private final Orders orders;
  private final MeterRegistry metrics;
  private final Logger log = LoggerFactory.getLogger(Processor.class);

  Processor(JdbcTemplate db, Orders orders, MeterRegistry metrics) {
    this.db = db;
    this.orders = orders;
    this.metrics = metrics;
  }

  static boolean simulate(String mode, int retry) {
    if (
      mode.equals("DEAD") || (mode.equals("RETRY") && retry == 0)
    ) throw new IllegalStateException("Simulated gateway timeout");
    return !mode.equals("FAIL");
  }

  @RabbitListener(queues = "payments")
  @Transactional
  public void receive(String body) {
    String[] parts = body.split(":");
    long id = Long.parseLong(parts[0]);
    try (
      var ignored = MDC.putCloseable(
        "trace",
        UUID.fromString(parts[1]).toString()
      )
    ) {
      var order = db.queryForMap(
        "select status,mode from orders where id=? for update",
        id
      );
      if (!"PENDING".equals(order.get("status"))) {
        metrics.counter("payment.skipped").increment();
        return;
      }
      var context = RetrySynchronizationManager.getContext();
      boolean paid = simulate(
        (String) order.get("mode"),
        context == null ? 0 : context.getRetryCount()
      );
      db.update("insert into payments(purchase,paid) values(?,?)", id, paid);
      db.update(
        "update orders set status=? where id=?",
        paid ? "PAID" : "FAILED",
        id
      );
      if (!paid) {
        orders.release(id);
        metrics.counter("payment.declined").increment();
      }
      metrics.counter("payment.completed").increment();
      log.info("Payment order={} paid={}", id, paid);
    } catch (RuntimeException failure) {
      metrics.counter("payment.error").increment();
      throw failure;
    }
  }
}
