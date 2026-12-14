package com.sgi.auto.pos;

import com.sgi.auto.pos.dto.ResumenVentasHoyDTO;
import com.sgi.auto.reportes.dto.VentaReporteDTO;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface VentaRepositorio extends JpaRepository<Venta, Long> {

    @Query("""
        SELECT new com.sgi.auto.reportes.dto.VentaReporteDTO(
            v.id, v.numeroVenta, vendedor.nombreCompleto,
            COALESCE(cliente.nombreCompleto, v.nombreClienteAnonimo), v.metodoPago,
            v.totalCop, SIZE(v.items), v.creadoEn)
        FROM Venta v LEFT JOIN v.vendedor vendedor LEFT JOIN v.cliente cliente
        WHERE v.estado = 'COMPLETADA' AND v.creadoEn >= :inicio AND v.creadoEn < :fin
          AND (:vendedorId IS NULL OR vendedor.id = :vendedorId)
          AND v.metodoPago = COALESCE(:metodoPago, v.metodoPago)
        ORDER BY v.creadoEn DESC, v.id DESC
        """)
    List<VentaReporteDTO> consultarReporteVentas(@Param("inicio") OffsetDateTime inicio,
                                                   @Param("fin") OffsetDateTime fin,
                                                   @Param("vendedorId") Long vendedorId,
                                                   @Param("metodoPago") MetodoPago metodoPago);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Venta v WHERE v.id = :id")
    Optional<Venta> buscarParaAnular(@Param("id") Long id);

    // Verificar idempotencia
    Optional<Venta> findByClaveIdempotencia(String claveIdempotencia);

    // Historial de ventas de un cliente
    @Query("SELECT v FROM Venta v WHERE v.cliente.id = :clienteId ORDER BY v.creadoEn DESC")
    Page<Venta> ventasPorCliente(@Param("clienteId") Long clienteId, Pageable pageable);

    // Ventas del día para reportes
    @Query("""
        SELECT v FROM Venta v LEFT JOIN v.vendedor vendedor
        WHERE v.estado = 'COMPLETADA'
          AND v.creadoEn >= :inicioDia
          AND v.creadoEn < :finDia
          AND (:vendedorId IS NULL OR vendedor.id = :vendedorId)
        ORDER BY v.creadoEn DESC
        """)
    Page<Venta> ventasDeHoy(@Param("inicioDia") OffsetDateTime inicioDia, @Param("finDia") OffsetDateTime finDia,
                           @Param("vendedorId") Long vendedorId, Pageable pageable);

    @Query("""
        SELECT new com.sgi.auto.pos.dto.ResumenVentasHoyDTO(COUNT(v), COALESCE(SUM(v.totalCop), 0))
        FROM Venta v
        WHERE v.estado = 'COMPLETADA' AND v.vendedor.id = :vendedorId
          AND v.creadoEn >= :inicioDia AND v.creadoEn < :finDia
        """)
    ResumenVentasHoyDTO resumirVentasDeVendedor(@Param("vendedorId") Long vendedorId,
                                               @Param("inicioDia") OffsetDateTime inicioDia,
                                               @Param("finDia") OffsetDateTime finDia);

    // Búsqueda por el código escaneado del código de barras de la factura
    Optional<Venta> findByCodigoSeguro(String codigoSeguro);

    boolean existsByCodigoSeguro(String codigoSeguro);
}
