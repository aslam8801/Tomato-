package com.tomato.live.domain;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class ApiModels {
    private ApiModels() {
    }

    public enum Role {
        CUSTOMER, RESTAURANT, RIDER, ADMIN
    }

    public enum OrderStatus {
        PENDING_PAYMENT, PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED, CANCELLED
    }

    public record ActorPrincipal(String id, Role role) {
    }

    public record Coordinates(
            @NotNull Double lat,
            @NotNull Double lng
    ) {
    }

    public record CreateOrderRequest(
            @NotBlank String restaurant_id,
            @NotNull @Positive BigDecimal total,
            Coordinates pickup,
            @NotNull Coordinates dropoff,
            @PositiveOrZero Integer item_count
    ) {
    }

    public record OrderResponse(
            String id,
            String status,
            BigDecimal total,
            String customer_id,
            String restaurant_id,
            String rider_id,
            Coordinates pickup,
            Coordinates dropoff,
            Instant created_at,
            Instant updated_at,
            Integer eta_seconds
    ) {
    }

    public record StatusRequest(@NotBlank String status) {
    }

    public record LocationRequest(
            @NotNull Double lat,
            @NotNull Double lng,
            Instant timestamp
    ) {
    }

    public record LocationResponse(String rider_id, double lat, double lng, Instant timestamp) {
    }

    public record OfferResponse(String offer_id, String order_id) {
    }

    public record OffersResponse(List<OfferResponse> offers) {
    }

    public record EvalRequest(
            @Positive int riders,
            @Positive int restaurants,
            @Positive int customers,
            @NotNull Coordinates near,
            @Positive int rider_capacity
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EvalActor(String id, String token, Integer capacity) {
    }

    public record EvalActorsResponse(
            List<EvalActor> riders,
            List<EvalActor> restaurants,
            List<EvalActor> customers
    ) {
    }

    public record SupportRequest(String question, String order_id) {
    }

    public record SupportResponse(String answer, String order_id, List<ToolCall> tool_calls) {
    }

    public record ToolCall(String name, String result) {
    }

    public record PaymentData(String order_id, BigDecimal amount) {
    }

    public record PaymentEvent(String id, String type, PaymentData data) {
    }

    public record ErrorResponse(String error, String message, String path, Instant timestamp) {
    }

    public record PaymentReceipt(String status, String order_id) {
    }
}
