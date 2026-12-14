package com.sgi.auto.pos;

import com.sgi.auto.caja.SesionCaja;
import com.sgi.auto.usuarios.Usuario;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "devoluciones_venta")
@Getter @NoArgsConstructor @AllArgsConstructor @Builder
public class DevolucionVenta {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "item_venta_id", nullable = false)
    private ItemVenta itemVenta;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sesion_caja_id", nullable = false)
    private SesionCaja sesionCaja;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "registrado_por", nullable = false)
    private Usuario registradoPor;

    @Column(name = "clave_idempotencia", nullable = false, unique = true)
    private UUID claveIdempotencia;

    @Column(nullable = false)
    private int cantidad;

    @Column(name = "monto_cop", nullable = false, precision = 14, scale = 2)
    private BigDecimal montoCop;

    @Column(nullable = false, length = 250)
    private String motivo;

    @Column(name = "creado_en", nullable = false)
    private OffsetDateTime creadoEn;
}
