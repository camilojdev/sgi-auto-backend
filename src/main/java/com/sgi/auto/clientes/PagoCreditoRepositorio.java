package com.sgi.auto.clientes;

import java.math.BigDecimal;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PagoCreditoRepositorio extends JpaRepository<PagoCredito, Long> {
    boolean existsByCreditoIdAndNotasAndMontoCop(Long creditoId, String notas, BigDecimal montoCop);
}
