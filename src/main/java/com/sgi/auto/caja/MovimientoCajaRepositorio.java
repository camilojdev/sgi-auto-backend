package com.sgi.auto.caja;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface MovimientoCajaRepositorio extends JpaRepository<MovimientoCaja, Long> {

    boolean existsBySesionIdAndVentaIdAndTipo(Long sesionId, Long ventaId, TipoMovimientoCaja tipo);

    Optional<MovimientoCaja> findByVentaIdAndTipo(Long ventaId, TipoMovimientoCaja tipo);

    @Query(value = """
        SELECT COALESCE(SUM(CASE WHEN m.tipo_movimiento = 'EGRESO_DUENO'
            THEN -v.vuelto_entregado_cop ELSE v.vuelto_entregado_cop END), 0)
        FROM movimientos_caja m
        JOIN ventas v ON v.id = m.venta_id
        WHERE m.sesion_id = :sesionId
          AND v.metodo_pago = 'EFECTIVO'
          AND m.tipo_movimiento IN ('VENTA', 'VENTA_EFECTIVO', 'EGRESO_DUENO')
        """, nativeQuery = true)
    BigDecimal sumarVueltoNetoEnEfectivo(@Param("sesionId") Long sesionId);

    @Query("SELECT m FROM MovimientoCaja m WHERE m.sesion.id = :sesionId ORDER BY m.creadoEn ASC")
    List<MovimientoCaja> listarPorSesion(@Param("sesionId") Long sesionId);
}
