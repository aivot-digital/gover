package de.aivot.prosuna.backend.identity.dtos;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Confirms a directly entered email address with the code sent to it. */
public record EmailIdentityConfirmationRequestDTO(
        @NotBlank(message = "Geben Sie den Code ein.")
        @Size(max = 16, message = "Der Code besteht aus 6 Ziffern.")
        String code
) {
}
