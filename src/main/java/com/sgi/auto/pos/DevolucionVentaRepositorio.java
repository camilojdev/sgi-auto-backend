package com.sgi.auto.pos;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DevolucionVentaRepositorio extends JpaRepository<DevolucionVenta, Long> {
    Optional<DevolucionVenta> findByClaveIdempotencia(UUID claveIdempotencia);
    List<DevolucionVenta> findByItemVentaVentaIdOrderById(Long ventaId);
    boolean existsByItemVentaVentaId(Long ventaId);
}
