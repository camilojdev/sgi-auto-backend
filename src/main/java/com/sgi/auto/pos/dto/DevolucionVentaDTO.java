package com.sgi.auto.pos.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record DevolucionVentaDTO(
        @NotNull UUID claveIdempotencia,
        @NotNull Long itemVentaId,
        @Min(1) int cantidad,
        @NotBlank @Size(max = 250) String motivo
) {
    public record Linea(Long id, String producto, int vendidas, int devueltas) {}

    public record Movimiento(Long id, String producto, int cantidad, BigDecimal montoCop,
                             String motivo, OffsetDateTime creadoEn) {}

    public record Detalle(boolean cajaAbierta, List<Linea> items, List<Movimiento> devoluciones) {}
}
