package com.sgi.auto.reportes;

import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.reportes.dto.ResumenComercialDTO;
import com.sgi.auto.reportes.dto.ResumenComercialDTO.Punto;
import com.sgi.auto.reportes.dto.ResumenComercialDTO.Producto;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class ResumenComercialServicio {
    private static final ZoneId ZONA = ZoneId.of("America/Bogota");

    private final JdbcClient jdbc;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResumenComercialDTO obtener(Periodo periodo, LocalDate referencia) {
        LocalDate hoy = LocalDate.now(ZONA);
        LocalDate fecha = referencia != null ? referencia : hoy;
        if (fecha.isAfter(hoy) || fecha.getYear() < 1) {
            throw new ReglaNegocioExcepcion("Selecciona una fecha válida hasta hoy");
        }
        LocalDate desde = switch (periodo) {
            case DIA -> fecha;
            case MES -> fecha.withDayOfMonth(1);
            case ANIO -> fecha.withDayOfYear(1);
        };
        LocalDate fin = switch (periodo) {
            case DIA -> desde.plusDays(1);
            case MES -> desde.plusMonths(1);
            case ANIO -> desde.plusYears(1);
        };
        if (fin.isAfter(hoy.plusDays(1))) fin = hoy.plusDays(1);
        var parametros = Map.of(
                "desde", desde.atStartOfDay(ZONA).toOffsetDateTime(),
                "fin", fin.atStartOfDay(ZONA).toOffsetDateTime());
        String agrupacion = periodo == Periodo.ANIO ? "month" : "day";

        var datos = jdbc.sql("""
                SELECT CAST(date_trunc(:agrupacion, fecha AT TIME ZONE 'America/Bogota') AS date) AS periodo,
                       SUM(ventas) AS ventas, SUM(ventas_cop) AS ventas_cop, SUM(cobros_cop) AS cobros_cop,
                       SUM(devoluciones_cop) AS devoluciones_cop, SUM(gastos_cop) AS gastos_cop
                FROM (
                    SELECT creado_en AS fecha, 1 AS ventas, total_cop AS ventas_cop,
                           GREATEST(0, monto_efectivo_cop - CASE WHEN metodo_pago = 'EFECTIVO'
                               THEN vuelto_entregado_cop ELSE 0 END) + monto_transferencia_cop AS cobros_cop,
                           0 AS devoluciones_cop, 0 AS gastos_cop
                    FROM ventas
                    WHERE estado = 'COMPLETADA' AND creado_en >= :desde AND creado_en < :fin
                    UNION ALL
                    SELECT creado_en, 0, 0,
                           CASE WHEN tipo_movimiento = 'ABONO_CREDITO' THEN monto_cop ELSE 0 END,
                           CASE WHEN tipo_movimiento::text = 'DEVOLUCION_VENTA' THEN monto_cop ELSE 0 END,
                           CASE WHEN tipo_movimiento = 'GASTO' THEN monto_cop ELSE 0 END
                    FROM movimientos_caja
                    WHERE tipo_movimiento::text IN ('GASTO', 'DEVOLUCION_VENTA', 'ABONO_CREDITO')
                      AND creado_en >= :desde AND creado_en < :fin
                ) movimientos
                GROUP BY 1
                """).params(parametros).param("agrupacion", agrupacion)
                .query((rs, fila) -> new Punto(rs.getObject("periodo", LocalDate.class), rs.getLong("ventas"),
                        rs.getBigDecimal("ventas_cop"), rs.getBigDecimal("cobros_cop"), rs.getBigDecimal("devoluciones_cop"),
                        rs.getBigDecimal("gastos_cop")))
                .list().stream().collect(Collectors.toMap(Punto::fecha, Function.identity()));
        LocalDate limite = fin;
        var serie = Stream.iterate(desde, f -> f.isBefore(limite),
                        f -> periodo == Periodo.ANIO ? f.plusMonths(1) : f.plusDays(1))
                .map(f -> datos.getOrDefault(f, new Punto(f, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)))
                .toList();

        var productos = jdbc.sql("""
                SELECT i.producto_id, MAX(i.nombre_producto_snapshot) AS nombre,
                       SUM(i.cantidad) AS unidades, SUM(i.subtotal_cop) AS subtotal
                FROM items_venta i JOIN ventas v ON v.id = i.venta_id
                WHERE v.estado = 'COMPLETADA' AND v.creado_en >= :desde AND v.creado_en < :fin
                GROUP BY i.producto_id
                ORDER BY unidades DESC, subtotal DESC, i.producto_id
                LIMIT 8
                """).params(parametros)
                .query((rs, fila) -> new Producto(rs.getLong("producto_id"), rs.getString("nombre"),
                        rs.getLong("unidades"), rs.getBigDecimal("subtotal")))
                .list();

        return new ResumenComercialDTO(desde, fin.minusDays(1), serie.stream().mapToLong(Punto::ventas).sum(),
                serie.stream().map(Punto::ventasCop).reduce(BigDecimal.ZERO, BigDecimal::add),
                serie.stream().map(Punto::cobrosCop).reduce(BigDecimal.ZERO, BigDecimal::add),
                serie.stream().map(Punto::devolucionesCop).reduce(BigDecimal.ZERO, BigDecimal::add),
                serie.stream().map(Punto::gastosCop).reduce(BigDecimal.ZERO, BigDecimal::add), serie, productos);
    }

    public enum Periodo { DIA, MES, ANIO }
}
