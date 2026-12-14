package com.sgi.auto.reportes;

import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.reportes.dto.MovimientoCajaReporteDTO;
import com.sgi.auto.reportes.dto.MovimientoCajaReporteDTO.Sesion;
import com.sgi.auto.reportes.dto.MovimientoCajaReporteDTO.Tipo;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class MovimientoCajaReporteServicio {
    private static final ZoneId ZONA_CO = ZoneId.of("America/Bogota");
    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public List<MovimientoCajaReporteDTO> consultar(LocalDate desde, LocalDate hasta, Long sesionId, Tipo tipo) {
        return jdbc.sql("""
                WITH movimientos AS (
                    SELECT m.id, m.creado_en, s.id AS sesion_id, titular.nombre_completo AS titular_caja,
                           COALESCE(actor.nombre_completo, vendedor.nombre_completo) AS registrado_por,
                           m.descripcion, m.venta_id, v.numero_venta,
                           CASE
                             WHEN m.tipo_movimiento::text IN ('VENTA', 'VENTA_EFECTIVO', 'VENTA_TRANSFERENCIA') THEN 'COBRO_VENTA'
                             WHEN m.tipo_movimiento = 'ABONO_CREDITO' THEN 'ABONO'
                             WHEN m.tipo_movimiento = 'GASTO' THEN 'GASTO'
                             WHEN m.tipo_movimiento::text = 'DEVOLUCION_VENTA' THEN 'DEVOLUCION'
                             WHEN m.tipo_movimiento = 'EGRESO_DUENO' AND m.venta_id IS NOT NULL THEN 'ANULACION'
                             WHEN m.tipo_movimiento = 'EGRESO_DUENO' AND m.descripcion ILIKE 'Préstamo a cliente:%' THEN 'PRESTAMO'
                             WHEN m.tipo_movimiento = 'EGRESO_DUENO' THEN 'RETIRO'
                             WHEN m.tipo_movimiento = 'APERTURA' THEN 'APERTURA'
                             WHEN m.tipo_movimiento = 'AJUSTE' THEN 'AJUSTE'
                             ELSE 'OTRO'
                           END AS tipo,
                           CASE
                             WHEN m.tipo_movimiento::text = 'VENTA' AND v.id IS NULL THEN NULL
                             WHEN m.tipo_movimiento::text = 'VENTA' THEN
                                 GREATEST(0, v.monto_efectivo_cop - CASE WHEN v.metodo_pago = 'EFECTIVO'
                                     THEN v.vuelto_entregado_cop ELSE 0 END) + v.monto_transferencia_cop
                             ELSE m.monto_cop
                           END AS monto_cop
                    FROM movimientos_caja m
                    JOIN sesiones_caja s ON s.id = m.sesion_id
                    JOIN usuarios titular ON titular.id = s.abierta_por
                    LEFT JOIN usuarios actor ON actor.id = m.registrado_por
                    LEFT JOIN ventas v ON v.id = m.venta_id
                    LEFT JOIN usuarios vendedor ON vendedor.id = v.vendedor_id
                        AND m.tipo_movimiento::text IN ('VENTA', 'VENTA_EFECTIVO', 'VENTA_TRANSFERENCIA')
                    WHERE m.creado_en >= :inicio AND m.creado_en < :fin
                      AND (CAST(:sesionId AS bigint) IS NULL OR m.sesion_id = :sesionId)
                )
                SELECT * FROM movimientos
                WHERE CAST(:tipo AS text) IS NULL OR tipo = :tipo
                ORDER BY creado_en DESC, id DESC
                """).params(limites(desde, hasta))
                .param("sesionId", sesionId)
                .param("tipo", tipo != null ? tipo.name() : null)
                .query((rs, fila) -> new MovimientoCajaReporteDTO(rs.getLong("id"),
                        rs.getObject("creado_en", OffsetDateTime.class), rs.getLong("sesion_id"),
                        rs.getString("titular_caja"), rs.getString("registrado_por"), Tipo.valueOf(rs.getString("tipo")),
                        rs.getString("descripcion"), rs.getObject("venta_id", Long.class), rs.getString("numero_venta"),
                        rs.getBigDecimal("monto_cop")))
                .list();
    }

    @Transactional(readOnly = true)
    public List<Sesion> sesiones(LocalDate desde, LocalDate hasta) {
        return jdbc.sql("""
                SELECT s.id, titular.nombre_completo, s.abierta_en, s.esta_abierta
                FROM sesiones_caja s JOIN usuarios titular ON titular.id = s.abierta_por
                WHERE EXISTS (
                    SELECT 1 FROM movimientos_caja m
                    WHERE m.sesion_id = s.id AND m.creado_en >= :inicio AND m.creado_en < :fin
                )
                ORDER BY s.abierta_en DESC, s.id DESC
                """).params(limites(desde, hasta))
                .query((rs, fila) -> new Sesion(rs.getLong("id"), rs.getString("nombre_completo"),
                        rs.getObject("abierta_en", OffsetDateTime.class), rs.getBoolean("esta_abierta")))
                .list();
    }

    private Map<String, OffsetDateTime> limites(LocalDate desde, LocalDate hasta) {
        if (desde.isAfter(hasta)) {
            throw new ReglaNegocioExcepcion("La fecha inicial debe ser anterior o igual a la fecha final");
        }
        return Map.of("inicio", desde.atStartOfDay(ZONA_CO).toOffsetDateTime(),
                "fin", hasta.plusDays(1).atStartOfDay(ZONA_CO).toOffsetDateTime());
    }
}
