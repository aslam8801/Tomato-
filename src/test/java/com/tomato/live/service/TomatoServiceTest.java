package com.tomato.live.service;

import com.tomato.live.domain.ApiModels;
import com.tomato.live.domain.ApiModels.ActorPrincipal;
import com.tomato.live.domain.ApiModels.Coordinates;
import com.tomato.live.domain.ApiModels.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
class TomatoServiceTest {
    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";
    private static final Coordinates NEAR = new Coordinates(12.9716, 77.5946);

    @Autowired
    private TomatoService service;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private ActorPrincipal rider;
    private ActorPrincipal restaurant;
    private ActorPrincipal customer;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM processed_payment_events");
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM dispatch_offers");
        jdbcTemplate.update("DELETE FROM rider_locations");
        jdbcTemplate.update("DELETE FROM tomato_orders");
        jdbcTemplate.update("DELETE FROM actors");
        ApiModels.EvalActorsResponse actors = service.createEvalActors(
                new ApiModels.EvalRequest(1, 1, 1, NEAR, 1));
        rider = principal(actors.riders().getFirst(), Role.RIDER);
        restaurant = principal(actors.restaurants().getFirst(), Role.RESTAURANT);
        customer = principal(actors.customers().getFirst(), Role.CUSTOMER);
    }

    @Test
    void idempotentOrderIsOnlyAcceptedAfterSignedPaymentAndDispatch() throws Exception {
        ApiModels.CreateOrderRequest request = orderRequest();
        var pending = service.createOrder(customer, "checkout-1", request);
        var duplicate = service.createOrder(customer, "checkout-1", request);
        assertEquals(pending.id(), duplicate.id());
        assertEquals("PENDING_PAYMENT", pending.status());
        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM actors", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tomato_orders", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM idempotency_keys", Integer.class));

        pay(pending.id(), pending.total());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_payment_events", Integer.class));
        var placed = service.getOrder(customer, pending.id());
        assertEquals("PLACED", placed.status());

        service.updateStatus(restaurant, pending.id(), new ApiModels.StatusRequest("ACCEPTED"));
        service.updateLocation(rider, new ApiModels.LocationRequest(NEAR.lat(), NEAR.lng(), Instant.now()));
        assertEquals(rider.id(), jdbcTemplate.queryForObject(
                "SELECT rider_id FROM rider_locations WHERE rider_id = ?", String.class, rider.id()));
        service.updateStatus(restaurant, pending.id(), new ApiModels.StatusRequest("READY"));

        var offer = service.listOffers(rider, rider.id()).offers().getFirst();
        var assigned = service.acceptOffer(rider, rider.id(), offer.offer_id());
        assertEquals(rider.id(), assigned.rider_id());
        assertEquals("READY", assigned.status());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM dispatch_offers", Integer.class));
        assertThrows(ResponseStatusException.class,
                () -> service.acceptOffer(rider, rider.id(), offer.offer_id()));
    }

    @Test
    void twoConcurrentAcceptsCannotAssignTheSameOfferTwice() throws Exception {
        var order = service.createOrder(customer, "checkout-race", orderRequest());
        pay(order.id(), order.total());
        service.updateStatus(restaurant, order.id(), new ApiModels.StatusRequest("ACCEPTED"));
        service.updateLocation(rider, new ApiModels.LocationRequest(NEAR.lat(), NEAR.lng(), Instant.now()));
        service.updateStatus(restaurant, order.id(), new ApiModels.StatusRequest("READY"));
        String offerId = service.listOffers(rider, rider.id()).offers().getFirst().offer_id();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> one = pool.submit(() -> acceptAfter(start, order.id(), offerId));
            Future<String> two = pool.submit(() -> acceptAfter(start, order.id(), offerId));
            start.countDown();
            int successes = (one.get() != null ? 1 : 0) + (two.get() != null ? 1 : 0);
            assertEquals(1, successes);
            assertEquals(rider.id(), service.getOrder(customer, order.id()).rider_id());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejectsForgedPaymentWebhook() throws Exception {
        var order = service.createOrder(customer, "checkout-forged", orderRequest());
        String body = paymentBody(order.id(), order.total().toPlainString());
        assertThrows(ResponseStatusException.class, () -> service.processPaymentWebhook(
                new ApiModels.PaymentEvent("event-forged", "payment.succeeded",
                        new ApiModels.PaymentData(order.id(), order.total())),
                body, "t=" + Instant.now().getEpochSecond() + ",v1=deadbeef"));
        assertEquals("PENDING_PAYMENT", service.getOrder(customer, order.id()).status());
    }

    private String acceptAfter(CountDownLatch start, String orderId, String offerId) throws Exception {
        start.await();
        try {
            service.acceptOffer(rider, rider.id(), offerId);
            return orderId;
        } catch (ResponseStatusException expectedForLosingRequest) {
            return null;
        }
    }

    private void pay(String orderId, java.math.BigDecimal amount) throws Exception {
        String body = paymentBody(orderId, amount.toPlainString());
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        String signature = sign(timestamp + "." + body);
        service.processPaymentWebhook(new ApiModels.PaymentEvent("event-" + orderId, "payment.succeeded",
                        new ApiModels.PaymentData(orderId, amount)),
                body, "t=" + timestamp + ",v1=" + signature);
    }

    private String paymentBody(String orderId, String amount) {
        return "{\"id\":\"event-test\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":" + amount + "}}";
    }

    private static String sign(String content) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
    }

    private ApiModels.CreateOrderRequest orderRequest() {
        return new ApiModels.CreateOrderRequest(restaurant.id(), new java.math.BigDecimal("450.00"),
                NEAR, NEAR, 1);
    }

    private static ActorPrincipal principal(ApiModels.EvalActor actor, Role role) {
        return new ActorPrincipal(actor.id(), role);
    }
}
