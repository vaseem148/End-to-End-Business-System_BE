package app.mizan.shared;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why somebody said no. */
public record Reason(@NotBlank @Size(max = 300) String reason) {}
