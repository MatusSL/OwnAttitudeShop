package com.ownattitude.shop.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

public record GuestCheckoutRequest(
    @NotEmpty @Size(max = 100) List<@NotNull @Valid Item> items
) {
    public record Item(@NotNull UUID productId, @NotNull @Min(1) @Max(999) Integer quantity) {}
}
