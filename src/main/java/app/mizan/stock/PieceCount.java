package app.mizan.stock;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** So many pieces of a product, as somebody typed it in. */
public record PieceCount(@NotNull Long productId, @Positive @Max(1_000_000) int qty) {}
