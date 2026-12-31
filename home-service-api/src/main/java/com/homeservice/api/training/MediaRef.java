package com.homeservice.api.training;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * A content file of the module shown in one language (training.yaml TrainingMediaRef).
 * @param language the language it is shown in
 * @param fileId one of the module's content files
 */
public record MediaRef(@NotNull @Pattern(regexp = "^[a-z]{2,3}$") String language, @NotNull UUID fileId) {
}
