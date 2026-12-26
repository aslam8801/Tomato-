package com.tomato.live.web;

import com.tomato.live.domain.ApiModels;
import com.tomato.live.domain.ApiModels.ActorPrincipal;
import com.tomato.live.service.TomatoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final TomatoService tomatoService;
    private final JsonMapper objectMapper;

    public ApiController(TomatoService tomatoService, JsonMapper objectMapper) {
        this.tomatoService = tomatoService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/eval/actors")
    public ApiModels.EvalActorsResponse createEvalActors(@Valid @RequestBody ApiModels.EvalRequest request) {
        return tomatoService.createEvalActors(request);
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiModels.OrderResponse createOrder(
            @AuthenticationPrincipal ActorPrincipal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ApiModels.CreateOrderRequest request) {
        return tomatoService.createOrder(principal, idempotencyKey, request);
    }

    @PostMapping("/orders/{id}/status")
    public ApiModels.OrderResponse updateStatus(@AuthenticationPrincipal ActorPrincipal principal,
                                                @PathVariable String id,
                                                @Valid @RequestBody ApiModels.StatusRequest request) {
        return tomatoService.updateStatus(principal, id, request);
    }

    @GetMapping("/orders/{id}")
    public ApiModels.OrderResponse getOrder(@AuthenticationPrincipal ActorPrincipal principal,
                                            @PathVariable String id) {
        return tomatoService.getOrder(principal, id);
    }

    @GetMapping(value = "/orders/{id}/track", produces = "text/event-stream")
    public SseEmitter trackOrder(@AuthenticationPrincipal ActorPrincipal principal, @PathVariable String id) {
        return tomatoService.trackOrder(principal, id);
    }

    @PostMapping("/riders/{id}/location")
    public ApiModels.LocationResponse updateLocation(@AuthenticationPrincipal ActorPrincipal principal,
                                                      @PathVariable String id,
                                                      @Valid @RequestBody ApiModels.LocationRequest request) {
        if (!principal.id().equals(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Riders may only update their own location");
        }
        return tomatoService.updateLocation(principal, request);
    }

    @GetMapping("/riders/{id}/offers")
    public ApiModels.OffersResponse offers(@AuthenticationPrincipal ActorPrincipal principal,
                                           @PathVariable String id) {
        return tomatoService.listOffers(principal, id);
    }

    @PostMapping("/riders/{id}/offers/{offerId}/accept")
    public ApiModels.OrderResponse acceptOffer(@AuthenticationPrincipal ActorPrincipal principal,
                                                @PathVariable String id,
                                                @PathVariable String offerId) {
        return tomatoService.acceptOffer(principal, id, offerId);
    }

    @PostMapping("/payments/webhook")
    public ApiModels.PaymentReceipt paymentWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestBody String rawBody) {
        try {
            ApiModels.PaymentEvent event = objectMapper.readValue(rawBody, ApiModels.PaymentEvent.class);
            return tomatoService.processPaymentWebhook(event, rawBody, signature);
        } catch (JacksonException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed payment event body");
        }
    }

    @PostMapping("/support/ask")
    public ApiModels.SupportResponse support(@AuthenticationPrincipal ActorPrincipal principal,
                                             @RequestBody ApiModels.SupportRequest request) {
        return tomatoService.answerSupport(principal, request);
    }
}
