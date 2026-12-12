package com.sgi.auto.reportes.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record ResumenComercialDTO(LocalDate desde, LocalDate hasta, long ventas,
                                  BigDecimal ventasCop, BigDecimal cobrosCop, BigDecimal devolucionesCop, BigDecimal gastosCop,
                                  List<Punto> serie, List<Producto> productos) {
    public record Punto(LocalDate fecha, long ventas, BigDecimal ventasCop, BigDecimal cobrosCop,
                        BigDecimal devolucionesCop, BigDecimal gastosCop) {}

    public record Producto(long id, String nombre, long unidades, BigDecimal subtotalCop) {}
}
