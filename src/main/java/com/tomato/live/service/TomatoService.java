package com.tomato.live.service;

import com.tomato.live.domain.ApiModels.ActorPrincipal;
import com.tomato.live.domain.ApiModels.Coordinates;
import com.tomato.live.domain.ApiModels.OrderStatus;
import com.tomato.live.domain.ApiModels.Role;
import com.tomato.live.domain.ActorEntity;
import com.tomato.live.domain.DispatchOfferEntity;
import com.tomato.live.domain.IdempotencyKeyEntity;
import com.tomato.live.domain.Order;
import com.tomato.live.domain.ProcessedPaymentEventEntity;
import com.tomato.live.domain.RiderLocation;
import com.tomato.live.repository.ActorRepository;
import com.tomato.live.repository.DispatchOfferRepository;
import com.tomato.live.repository.IdempotencyKeyRepository;
import com.tomato.live.repository.OrderRepository;
import com.tomato.live.repository.ProcessedPaymentEventRepository;
import com.tomato.live.repository.RiderLocationRepository;
import com.tomato.live.security.JwtService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static com.tomato.live.domain.ApiModels.*;

@Service
@Transactional
public class TomatoService {
    private static final double DISPATCH_RADIUS_KM = 5.0;
    private static final long OFFER_TTL_SECONDS = 30;
    private static final long RIDER_OFFLINE_SECONDS = 60;

    private final Map<String, CopyOnWriteArrayList<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final ActorRepository actorRepository;
    private final OrderRepository orderRepository;
    private final RiderLocationRepository riderLocationRepository;
    private final DispatchOfferRepository dispatchOfferRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final ProcessedPaymentEventRepository processedPaymentEventRepository;
    private final JwtService jwtService;
    private final boolean evalEnabled;
    private final String webhookSecret;

    public TomatoService(ActorRepository actorRepository,
                         OrderRepository orderRepository,
                         RiderLocationRepository riderLocationRepository,
                         DispatchOfferRepository dispatchOfferRepository,
                         IdempotencyKeyRepository idempotencyKeyRepository,
                         ProcessedPaymentEventRepository processedPaymentEventRepository,
                         JwtService jwtService,
                         @Value("${app.eval.enabled:false}") boolean evalEnabled,
                         @Value("${app.payment.webhook-secret:whsec_aiopen_r2_test}") String webhookSecret) {
        this.actorRepository = actorRepository;
        this.orderRepository = orderRepository;
        this.riderLocationRepository = riderLocationRepository;
        this.dispatchOfferRepository = dispatchOfferRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.processedPaymentEventRepository = processedPaymentEventRepository;
        this.jwtService = jwtService;
        this.evalEnabled = evalEnabled;
        this.webhookSecret = webhookSecret;
    }

    public EvalActorsResponse createEvalActors(EvalRequest request) {
        if (!evalEnabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Eval actor endpoint is disabled");
        }
        synchronized (this) {
            List<EvalActor> riders = new ArrayList<>();
            List<EvalActor> restaurants = new ArrayList<>();
            List<EvalActor> customers = new ArrayList<>();
            for (int i = 0; i < request.riders(); i++) {
                ActorEntity actor = createActor(Role.RIDER, request.rider_capacity(), null);
                riders.add(new EvalActor(actor.id(), jwtService.issue(actor.id(), actor.role()), actor.capacity()));
            }
            for (int i = 0; i < request.restaurants(); i++) {
                ActorEntity actor = createActor(Role.RESTAURANT, null, request.near());
                restaurants.add(new EvalActor(actor.id(), jwtService.issue(actor.id(), actor.role()), null));
            }
            for (int i = 0; i < request.customers(); i++) {
                ActorEntity actor = createActor(Role.CUSTOMER, null, null);
                customers.add(new EvalActor(actor.id(), jwtService.issue(actor.id(), actor.role()), null));
            }
            return new EvalActorsResponse(riders, restaurants, customers);
        }
    }

    public synchronized OrderResponse createOrder(ActorPrincipal principal, String idempotencyKey,
                                                   CreateOrderRequest request) {
        requireRole(principal, Role.CUSTOMER);
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw badRequest("Idempotency-Key header is required");
        }
        validateCoordinates(request.dropoff());
        Coordinates pickup = request.pickup();
        if (pickup != null) {
            validateCoordinates(pickup);
        }
        requireActor(principal.id(), Role.CUSTOMER);
        IdempotencyKeyEntity previousKey =
                idempotencyKeyRepository.findByCustomerIdAndKey(principal.id(), idempotencyKey).orElse(null);
        if (previousKey != null) {
            Order previous = findOrder(previousKey.orderId());
            return previous.response(etaFor(previous));
        }
        ActorEntity restaurant = actorRepository.findById(request.restaurant_id()).orElse(null);
        if (restaurant == null || restaurant.role() != Role.RESTAURANT) {
            throw badRequest("restaurant_id is not a known restaurant");
        }
        if (pickup == null) {
            pickup = restaurant.location();
        }
        Order order = new Order(UUID.randomUUID().toString(), principal.id(), restaurant.id(),
                request.total(), pickup, request.dropoff(),
                request.item_count() == null ? 1 : request.item_count(), OrderStatus.PENDING_PAYMENT);
        orderRepository.saveAndFlush(order);
        idempotencyKeyRepository.save(new IdempotencyKeyEntity(principal.id(), idempotencyKey, order.id()));
        publish(order);
        return order.response(null);
    }

    public synchronized OrderResponse getOrder(ActorPrincipal principal, String orderId) {
        Order order = findOrder(orderId);
        authorizeOrderAccess(principal, order);
        return order.response(etaFor(order));
    }

    public synchronized OrderResponse updateStatus(ActorPrincipal principal, String orderId, StatusRequest request) {
        Order order = findOrder(orderId);
        OrderStatus next;
        try {
            next = OrderStatus.valueOf(request.status().trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw badRequest("Unknown order status");
        }
        OrderStatus current = order.status();
        if (next == OrderStatus.CANCELLED) {
            boolean customerAllowed = principal.role() == Role.CUSTOMER
                    && principal.id().equals(order.customerId())
                    && (current == OrderStatus.PENDING_PAYMENT || current == OrderStatus.PLACED);
            boolean restaurantAllowed = principal.role() == Role.RESTAURANT
                    && principal.id().equals(order.restaurantId())
                    && (current == OrderStatus.ACCEPTED || current == OrderStatus.READY);
            if (!customerAllowed && !restaurantAllowed && principal.role() != Role.ADMIN) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot cancel this order");
            }
            if (current == OrderStatus.PICKED_UP || current == OrderStatus.DELIVERED) {
                throw conflict("An order cannot be cancelled after pickup");
            }
            clearOrderOffer(order);
            order.setStatus(next);
        } else {
            boolean valid = (current == OrderStatus.PLACED && next == OrderStatus.ACCEPTED
                    && (principal.role() == Role.ADMIN
                    || (principal.role() == Role.RESTAURANT && principal.id().equals(order.restaurantId()))))
                    || (current == OrderStatus.ACCEPTED && next == OrderStatus.READY
                    && (principal.role() == Role.ADMIN
                    || (principal.role() == Role.RESTAURANT && principal.id().equals(order.restaurantId()))))
                    || (current == OrderStatus.READY && next == OrderStatus.PICKED_UP
                    && order.riderId() != null && principal.role() == Role.RIDER
                    && principal.id().equals(order.riderId()))
                    || (current == OrderStatus.PICKED_UP && next == OrderStatus.DELIVERED
                    && order.riderId() != null && principal.role() == Role.RIDER
                    && principal.id().equals(order.riderId()));
            if (!valid) {
                throw conflict("Illegal order status transition: " + current + " -> " + next);
            }
            order.setStatus(next);
            if (next == OrderStatus.READY) {
                orderRepository.save(order);
                attemptDispatch(order.id());
            }
        }
        orderRepository.save(order);
        publish(order);
        return order.response(etaFor(order));
    }

    public synchronized LocationResponse updateLocation(ActorPrincipal principal, LocationRequest request) {
        requireRole(principal, Role.RIDER);
        validateCoordinates(new Coordinates(request.lat(), request.lng()));
        Instant now = request.timestamp() == null ? Instant.now() : request.timestamp();
        if (now.isAfter(Instant.now().plusSeconds(30)) || now.isBefore(Instant.now().minusSeconds(120))) {
            throw badRequest("Location timestamp must be within 120 seconds of server time");
        }
        ActorEntity rider = requireActor(principal.id(), Role.RIDER);
        RiderLocation previous = riderLocationRepository.findById(principal.id()).orElse(null);
        if (previous != null && now.isBefore(previous.timestamp())) {
            throw conflict("Stale rider location timestamp");
        }
        RiderLocation location = new RiderLocation(principal.id(), request.lat(), request.lng(), now);
        riderLocationRepository.save(location);
        rider.setLocation(new Coordinates(location.lat(), location.lng()));
        actorRepository.save(rider);
        for (Order order : orderRepository.findAllByRiderId(principal.id())) {
            if (principal.id().equals(order.riderId())
                    && (order.status() == OrderStatus.READY || order.status() == OrderStatus.PICKED_UP)) {
                publish(order);
            }
        }
        return new LocationResponse(principal.id(), location.lat(), location.lng(), location.timestamp());
    }

    public synchronized OffersResponse listOffers(ActorPrincipal principal, String riderId) {
        requireRole(principal, Role.RIDER);
        if (!principal.id().equals(riderId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Riders may only view their own offers");
        }
        expireOffers();
        List<OfferResponse> result = dispatchOfferRepository.findAllByRiderIdAndActiveTrue(riderId).stream()
                .filter(offer -> offer.expiresAt().isAfter(Instant.now()))
                .map(offer -> new OfferResponse(offer.id(), offer.orderId()))
                .toList();
        return new OffersResponse(result);
    }

    public synchronized OrderResponse acceptOffer(ActorPrincipal principal, String riderId, String offerId) {
        requireRole(principal, Role.RIDER);
        if (!principal.id().equals(riderId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Riders may only accept their own offers");
        }
        DispatchOfferEntity offer = dispatchOfferRepository.findByIdForUpdate(offerId).orElse(null);
        if (offer == null || !offer.active() || !offer.riderId().equals(riderId)
                || offer.expiresAt().isBefore(Instant.now())) {
            if (offer != null) {
                expireOffer(offer);
            }
            throw conflict("Offer is no longer active");
        }
        Order order = findOrder(offer.orderId());
        if (order.status() != OrderStatus.READY || order.riderId() != null) {
            expireOffer(offer);
            throw conflict("Order is no longer available");
        }
        offer.deactivate();
        dispatchOfferRepository.save(offer);
        order.setRiderId(riderId);
        orderRepository.save(order);
        publish(order);
        return order.response(etaFor(order));
    }

    public synchronized SseEmitter trackOrder(ActorPrincipal principal, String orderId) {
        Order order = findOrder(orderId);
        authorizeOrderAccess(principal, order);
        SseEmitter emitter = new SseEmitter(0L);
        CopyOnWriteArrayList<SseEmitter> listeners =
                subscribers.computeIfAbsent(orderId, ignored -> new CopyOnWriteArrayList<>());
        listeners.add(emitter);
        emitter.onCompletion(() -> listeners.remove(emitter));
        emitter.onTimeout(() -> listeners.remove(emitter));
        emitter.onError(ignored -> listeners.remove(emitter));
        sendEvent(emitter, order);
        return emitter;
    }

    public synchronized PaymentReceipt processPaymentWebhook(PaymentEvent event, String rawBody,
                                                               String signatureHeader) {
        verifyWebhookSignature(rawBody, signatureHeader);
        if (event == null || event.id() == null || event.id().isBlank()
                || !"payment.succeeded".equals(event.type()) || event.data() == null
                || event.data().order_id() == null || event.data().amount() == null) {
            throw badRequest("Malformed or unsupported payment event");
        }
        if (processedPaymentEventRepository.existsById(event.id())) {
            return new PaymentReceipt("duplicate", event.data().order_id());
        }
        Order order = findOrder(event.data().order_id());
        if (order.status() != OrderStatus.PENDING_PAYMENT) {
            processedPaymentEventRepository.save(
                    new ProcessedPaymentEventEntity(event.id(), order.id(), "ignored"));
            return new PaymentReceipt("ignored", order.id());
        }
        if (order.total().compareTo(event.data().amount()) != 0) {
            throw conflict("Payment amount does not match order total");
        }
        order.setStatus(OrderStatus.PLACED);
        processedPaymentEventRepository.save(new ProcessedPaymentEventEntity(event.id(), order.id(), "processed"));
        orderRepository.save(order);
        publish(order);
        return new PaymentReceipt("processed", order.id());
    }

    public synchronized SupportResponse answerSupport(ActorPrincipal principal, SupportRequest request) {
        requireRole(principal, Role.CUSTOMER, Role.ADMIN);
        if (request == null || request.order_id() == null || request.order_id().isBlank()) {
            return new SupportResponse("Please provide the order_id so I can look up its live status.",
                    null, List.of());
        }
        Order order = findOrder(request.order_id());
        authorizeOrderAccess(principal, order);
        String normalized = request.question() == null ? "" : request.question().toLowerCase();
        List<ToolCall> calls = new ArrayList<>();
        calls.add(new ToolCall("get_order_status", order.status().name()));
        String answer;
        if (normalized.contains("where") || normalized.contains("track") || normalized.contains("location")) {
            if (order.riderId() == null) {
                answer = "Your order is " + order.status()
                        + " and no rider has been assigned yet.";
            } else {
                RiderLocation location = riderLocationRepository.findById(order.riderId()).orElse(null);
                if (location == null || isOffline(location)) {
                    answer = "Your order is " + order.status()
                            + ". The assigned rider's latest location is currently unavailable.";
                } else {
                    calls.add(new ToolCall("get_rider_location",
                            location.lat() + "," + location.lng()));
                    answer = "Your order is " + order.status() + ". Your rider is at "
                            + location.lat() + ", " + location.lng() + "."
                            + etaText(order);
                }
            }
        } else if (normalized.contains("late") || normalized.contains("delay")) {
            Duration age = Duration.between(order.updatedAt(), Instant.now());
            String reason = switch (order.status()) {
                case PENDING_PAYMENT -> "payment is still pending";
                case PLACED -> "the restaurant has not accepted the order yet";
                case ACCEPTED -> "the restaurant is still preparing the order";
                case READY -> order.riderId() == null
                        ? "dispatch is looking for an available nearby rider"
                        : "the order is waiting for pickup";
                case PICKED_UP -> "the rider is still travelling to the delivery address";
                case DELIVERED -> "the order is already delivered";
                case CANCELLED -> "the order was cancelled";
            };
            calls.add(new ToolCall("classify_delay_reason", reason));
            answer = "The latest order data shows " + reason + ". Current status: "
                    + order.status() + "; time in this status: " + age.toMinutes() + " minute(s).";
        } else {
            answer = "Your order is currently " + order.status() + "." + etaText(order);
        }
        return new SupportResponse(answer, order.id(), calls);
    }

    @Scheduled(fixedDelay = 1000)
    public synchronized void expireAndRetryOffers() {
        expireOffers();
        for (Order order : orderRepository.findAll()) {
            boolean hasActiveOffer = dispatchOfferRepository
                    .findFirstByOrderIdAndActiveTrue(order.id()).filter(offer -> offer.expiresAt().isAfter(Instant.now()))
                    .isPresent();
            if (order.status() == OrderStatus.READY && order.riderId() == null && !hasActiveOffer) {
                attemptDispatch(order.id());
            }
        }
    }

    private synchronized void attemptDispatch(String orderId) {
        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null || order.status() != OrderStatus.READY || order.riderId() != null
                || dispatchOfferRepository.findFirstByOrderIdAndActiveTrue(orderId)
                .filter(offer -> offer.expiresAt().isAfter(Instant.now())).isPresent()) {
            return;
        }
        ActorEntity restaurant = actorRepository.findById(order.restaurantId()).orElse(null);
        Coordinates origin = order.pickup() != null ? order.pickup()
                : restaurant == null ? null : restaurant.location();
        if (origin == null) {
            return;
        }
        Map<String, RiderLocation> currentLocations = riderLocationRepository.findAll().stream()
                .collect(Collectors.toMap(RiderLocation::riderId, location -> location));
        List<Order> existingOrders = orderRepository.findAll();
        List<DispatchOfferEntity> activeOffers = dispatchOfferRepository.findAllByActiveTrue();
        ActorEntity nearest = actorRepository.findAllByRole(Role.RIDER).stream()
                .filter(rider -> isAvailable(rider, order, currentLocations, existingOrders, activeOffers))
                .filter(rider -> distanceKm(origin.lat(), origin.lng(),
                        currentLocations.get(rider.id()).lat(), currentLocations.get(rider.id()).lng())
                        <= DISPATCH_RADIUS_KM)
                .min(Comparator.comparingDouble(rider ->
                        distanceKm(origin.lat(), origin.lng(), currentLocations.get(rider.id()).lat(),
                                currentLocations.get(rider.id()).lng())))
                .orElse(null);
        if (nearest == null) {
            return;
        }
        DispatchOfferEntity offer = new DispatchOfferEntity(UUID.randomUUID().toString(), order.id(),
                nearest.id(), Instant.now().plusSeconds(OFFER_TTL_SECONDS));
        dispatchOfferRepository.save(offer);
        publish(order);
    }

    private boolean isAvailable(ActorEntity rider, Order candidateOrder,
                                Map<String, RiderLocation> currentLocations,
                                List<Order> existingOrders, List<DispatchOfferEntity> activeOffers) {
        RiderLocation location = currentLocations.get(rider.id());
        if (location == null || isOffline(location)) {
            return false;
        }
        long assignedItems = existingOrders.stream()
                .filter(order -> rider.id().equals(order.riderId()))
                .filter(order -> order.status() != OrderStatus.DELIVERED
                        && order.status() != OrderStatus.CANCELLED)
                .mapToLong(Order::itemCount)
                .sum();
        long offeredItems = activeOffers.stream().filter(offer -> offer.active()
                        && offer.riderId().equals(rider.id()) && !offer.orderId().equals(candidateOrder.id()))
                .map(offer -> existingOrders.stream()
                        .filter(order -> order.id().equals(offer.orderId()))
                        .findFirst()
                        .orElse(null))
                .filter(java.util.Objects::nonNull)
                .mapToLong(Order::itemCount)
                .sum();
        return assignedItems + offeredItems + candidateOrder.itemCount() <= rider.capacity();
    }

    private void expireOffers() {
        Instant now = Instant.now();
        for (DispatchOfferEntity offer : dispatchOfferRepository.findAllByActiveTrue()) {
            if (!offer.expiresAt().isAfter(now)) {
                expireOffer(offer);
            }
        }
    }

    private void expireOffer(DispatchOfferEntity offer) {
        offer.deactivate();
        dispatchOfferRepository.save(offer);
    }

    private void clearOrderOffer(Order order) {
        dispatchOfferRepository.findFirstByOrderIdAndActiveTrue(order.id()).ifPresent(this::expireOffer);
    }

    private Integer etaFor(Order order) {
        if (order.riderId() == null) {
            return null;
        }
        RiderLocation location = riderLocationRepository.findById(order.riderId()).orElse(null);
        if (location == null || isOffline(location)) {
            return null;
        }
        double km = distanceKm(location.lat(), location.lng(), order.dropoff().lat(), order.dropoff().lng());
        return (int) Math.max(60, Math.ceil(km / 25.0 * 3600));
    }

    private String etaText(Order order) {
        Integer eta = etaFor(order);
        return eta == null ? "" : " Estimated arrival in about " + Math.max(1, eta / 60) + " minute(s).";
    }

    private void publish(Order order) {
        for (SseEmitter emitter : subscribers.getOrDefault(order.id(), new CopyOnWriteArrayList<>())) {
            sendEvent(emitter, order);
        }
    }

    private void sendEvent(SseEmitter emitter, Order order) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", order.id());
            payload.put("status", order.status().name());
            payload.put("total", order.total());
            payload.put("rider_id", order.riderId());
            RiderLocation riderLocation = order.riderId() == null
                    ? null
                    : riderLocationRepository.findById(order.riderId()).orElse(null);
            payload.put("rider_location", riderLocation == null || isOffline(riderLocation)
                    ? null : Map.of("lat", riderLocation.lat(), "lng", riderLocation.lng()));
            payload.put("eta_seconds", etaFor(order));
            emitter.send(SseEmitter.event().name("order_update").data(payload));
        } catch (IOException exception) {
            emitter.completeWithError(exception);
        }
    }

    private void verifyWebhookSignature(String rawBody, String signatureHeader) {
        if (rawBody == null || signatureHeader == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing webhook signature");
        }
        String timestamp = null;
        String signature = null;
        for (String part : signatureHeader.split(",")) {
            String[] keyValue = part.trim().split("=", 2);
            if (keyValue.length == 2) {
                if ("t".equals(keyValue[0])) timestamp = keyValue[1];
                if ("v1".equals(keyValue[0])) signature = keyValue[1];
            }
        }
        try {
            long eventTime = Long.parseLong(timestamp);
            if (Math.abs(Instant.now().getEpochSecond() - eventTime) > 300) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Webhook timestamp is outside tolerance");
            }
            String expected = hmacSha256(webhookSecret, timestamp + "." + rawBody);
            if (signature == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                    signature.getBytes(StandardCharsets.US_ASCII))) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid webhook signature");
            }
        } catch (NumberFormatException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Malformed webhook signature");
        }
    }

    private static String hmacSha256(String secret, String input) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] bytes = mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(bytes);
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }

    private ActorEntity createActor(Role role, Integer capacity, Coordinates location) {
        ActorEntity actor = new ActorEntity(UUID.randomUUID().toString(), role,
                capacity == null ? 0 : capacity, location);
        return actorRepository.save(actor);
    }

    private ActorEntity requireActor(String actorId, Role expectedRole) {
        ActorEntity actor = actorRepository.findById(actorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Actor does not exist"));
        if (actor.role() != expectedRole) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This action is not allowed for your role");
        }
        return actor;
    }

    private Order findOrder(String orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
    }

    private void authorizeOrderAccess(ActorPrincipal principal, Order order) {
        boolean allowed = principal.role() == Role.ADMIN
                || (principal.role() == Role.CUSTOMER && principal.id().equals(order.customerId()))
                || (principal.role() == Role.RESTAURANT && principal.id().equals(order.restaurantId()))
                || (principal.role() == Role.RIDER && principal.id().equals(order.riderId()));
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot access this order");
        }
    }

    private static void requireRole(ActorPrincipal principal, Role... roles) {
        for (Role role : roles) {
            if (principal.role() == role) {
                return;
            }
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This action is not allowed for your role");
    }

    private static void validateCoordinates(Coordinates coordinates) {
        if (coordinates == null || coordinates.lat() == null || coordinates.lng() == null
                || !Double.isFinite(coordinates.lat()) || !Double.isFinite(coordinates.lng())
                || coordinates.lat() < -90 || coordinates.lat() > 90
                || coordinates.lng() < -180 || coordinates.lng() > 180) {
            throw badRequest("Coordinates must be finite latitude/longitude values within valid ranges");
        }
    }

    private boolean isOffline(RiderLocation location) {
        return location == null || location.timestamp().isBefore(Instant.now().minusSeconds(RIDER_OFFLINE_SECONDS));
    }

    private static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double earthRadiusKm = 6371.0;
        double latDistance = Math.toRadians(lat2 - lat1);
        double lngDistance = Math.toRadians(lng2 - lng1);
        double a = Math.sin(latDistance / 2) * Math.sin(latDistance / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(lngDistance / 2) * Math.sin(lngDistance / 2);
        return 2 * earthRadiusKm * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

}
