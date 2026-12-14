package com.sgi.auto.reportes.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record MovimientoCajaReporteDTO(long id, OffsetDateTime fecha, long sesionId,
                                        String titularCaja, String registradoPor, Tipo tipo,
                                        String concepto, Long ventaId, String numeroVenta,
                                        BigDecimal montoCop) {
    public enum Tipo {
        COBRO_VENTA, ABONO, GASTO, DEVOLUCION, ANULACION, RETIRO, PRESTAMO, APERTURA, AJUSTE, OTRO
    }

    public record Sesion(long id, String titularCaja, OffsetDateTime abiertaEn, boolean abierta) {}
}
