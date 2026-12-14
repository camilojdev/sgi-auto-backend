package com.sgi.auto.reportes.dto;

import com.sgi.auto.pos.MetodoPago;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record VentaReporteDTO(
        Long id,
        String numeroVenta,
        String nombreVendedor,
        String nombreCliente,
        MetodoPago metodoPago,
        BigDecimal totalCop,
        int cantidadItems,
        OffsetDateTime fecha
) {}
