package hu.flowwolf.orderservice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateOrderRequest(
        @NotBlank @Email @Size(max = 254) String customerEmail,
        @NotEmpty List<@NotNull @Valid Item> items
) {
    public record Item(@NotNull @Positive Long productId, @NotNull @Positive Integer quantity) {
    }
}
