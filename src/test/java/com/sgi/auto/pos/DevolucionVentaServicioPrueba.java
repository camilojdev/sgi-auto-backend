package com.sgi.auto.pos;

import com.sgi.auto.caja.*;
import com.sgi.auto.clientes.ClienteRepositorio;
import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.inventario.MovimientoStockRepositorio;
import com.sgi.auto.inventario.Producto;
import com.sgi.auto.inventario.ProductoRepositorio;
import com.sgi.auto.inventario.TipoMovimientoStock;
import com.sgi.auto.pos.dto.DevolucionVentaDTO;
import com.sgi.auto.usuarios.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DevolucionVentaServicioPrueba {
    @Mock VentaRepositorio ventaRepositorio;
    @Mock DevolucionVentaRepositorio devolucionRepositorio;
    @Mock ProductoRepositorio productoRepositorio;
    @Mock MovimientoStockRepositorio movimientoStockRepositorio;
    @Mock MovimientoCajaRepositorio movimientoCajaRepositorio;
    @Mock SesionCajaRepositorio sesionCajaRepositorio;
    @Mock CajaServicio cajaServicio;
    @Mock ClienteRepositorio clienteRepositorio;
    @InjectMocks DevolucionVentaServicio servicio;

    @Test
    void devolucionParcialAplicaDescuentoYNoDuplicaStockNiEfectivo() {
        Producto producto = new Producto();
        producto.setId(3L);
        producto.setStockActual(7);
        Venta venta = Venta.builder().estado(EstadoVenta.COMPLETADA).metodoPago(MetodoPago.EFECTIVO)
                .subtotalCop(new BigDecimal("60000")).totalCop(new BigDecimal("54000")).build();
        venta.setId(1L);
        ItemVenta item = ItemVenta.builder().id(2L).venta(venta).producto(producto)
                .nombreProductoSnapshot("Repuesto").cantidad(3).subtotalCop(new BigDecimal("60000")).build();
        venta.setItems(List.of(item));
        SesionCaja caja = SesionCaja.builder()
                .totalEfectivoCop(new BigDecimal("60000")).totalVentasCop(new BigDecimal("54000")).build();
        caja.setId(4L);
        Usuario usuario = Usuario.builder().build();
        var solicitud = new DevolucionVentaDTO(UUID.randomUUID(), 2L, 1, "Devolución de prueba");
        var anterior = DevolucionVenta.builder().id(5L).itemVenta(item).cantidad(1)
                .motivo(solicitud.motivo()).montoCop(new BigDecimal("18000")).build();
        when(ventaRepositorio.buscarParaAnular(1L)).thenReturn(Optional.of(venta));
        when(devolucionRepositorio.findByClaveIdempotencia(solicitud.claveIdempotencia()))
                .thenReturn(Optional.empty(), Optional.of(anterior));
        when(devolucionRepositorio.findByItemVentaVentaIdOrderById(1L)).thenReturn(List.of(), List.of(anterior));
        when(productoRepositorio.buscarParaActualizarStock(3L)).thenReturn(Optional.of(producto));
        when(movimientoCajaRepositorio.findByVentaIdAndTipo(1L, TipoMovimientoCaja.VENTA))
                .thenReturn(Optional.of(MovimientoCaja.builder().sesion(caja).build()));
        when(sesionCajaRepositorio.buscarParaActualizar(4L)).thenReturn(Optional.of(caja));
        when(cajaServicio.calcularEfectivoEsperado(caja)).thenReturn(new BigDecimal("54000"));
        when(devolucionRepositorio.save(any(DevolucionVenta.class))).thenReturn(anterior);

        assertThat(servicio.registrar(1L, solicitud, usuario).montoCop()).isEqualByComparingTo("18000");
        assertThat(servicio.registrar(1L, solicitud, usuario).id()).isEqualTo(5L);
        assertThatThrownBy(() -> servicio.registrar(1L, new DevolucionVentaDTO(
                UUID.randomUUID(), 2L, 3, "Cantidad excesiva"), usuario))
                .isInstanceOf(ReglaNegocioExcepcion.class).hasMessageContaining("unidades disponibles");
        assertThat(producto.getStockActual()).isEqualTo(8);
        assertThat(caja.getTotalEfectivoCop()).isEqualByComparingTo("42000");
        assertThat(caja.getTotalVentasCop()).isEqualByComparingTo("36000");
        verify(devolucionRepositorio).save(argThat(d -> d.getMontoCop().compareTo(new BigDecimal("18000")) == 0));
        verify(movimientoStockRepositorio).save(argThat(m -> m.getTipoMovimiento() == TipoMovimientoStock.DEVOLUCION_SALIDA));
        verify(movimientoCajaRepositorio).save(argThat(m -> m.getTipo() == TipoMovimientoCaja.DEVOLUCION_VENTA
                && m.getMontoCop().compareTo(new BigDecimal("18000")) == 0));
    }
}
