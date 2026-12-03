package com.scaramutti.tms.fleet.dto;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * {@code trailerFamily} es texto y no el enum: con el enum, una familia fuera de la lista saldria como
 * cuerpo ilegible y no con su codigo. La base no guarda el byte nulo en un texto: se rechaza aca.
 */
public record FleetUnitCreateRequest(
    @NotNull FleetUnitKind kind,
    @NotNull @Size(max = 20) @Schema(example = "abc-123") String plate,
    @Size(max = 50) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "Volvo", nullable = true) String brand,
    @Size(max = 100) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "brazo grua", nullable = true) String detail,
    @Size(max = 50) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "FH", nullable = true) String model,
    @Min(1950) @Schema(example = "2019", nullable = true) Integer year,
    @Schema(example = "CAMACUNA", nullable = true) String trailerFamily
) {
    private static final String WITHOUT_NUL = "[^\\x00]*";
}
