package com.scaramutti.tms.fleet.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static com.scaramutti.tms.fleet.dto.FleetUnitCreateRequest.WITHOUT_NUL;

/** El minimo del motivo no va aca: con la anotacion saldria como cuerpo invalido y no con su codigo. */
public record FleetUnitUpdateRequest(
    @NotNull @Size(max = 20) @Schema(example = "abc-123") String plate,
    @Size(max = 200) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "Llego la placa del tramite", nullable = true)
    String plateChangeReason,
    @Size(max = 50) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "Volvo", nullable = true) String brand,
    @Size(max = 100) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "brazo grua", nullable = true) String detail,
    @Size(max = 50) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "FH", nullable = true) String model,
    @Min(1950) @Schema(example = "2019", nullable = true) Integer year,
    @Schema(example = "CAMACUNA", nullable = true) String trailerFamily
) {}
