package com.sgi.auto.pos;

import com.sgi.auto.caja.*;
import com.sgi.auto.clientes.ClienteRepositorio;
import com.sgi.auto.compartido.ConflictoExcepcion;
import com.sgi.auto.compartido.RecursoNoEncontradoExcepcion;
import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.inventario.MovimientoStock;
import com.sgi.auto.inventario.MovimientoStockRepositorio;
import com.sgi.auto.inventario.ProductoRepositorio;
import com.sgi.auto.inventario.TipoMovimientoStock;
import com.sgi.auto.pos.dto.DevolucionVentaDTO;
import com.sgi.auto.usuarios.Usuario;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class DevolucionVentaServicio {
    private final VentaRepositorio ventaRepositorio;
    private final DevolucionVentaRepositorio devolucionRepositorio;
    private final ProductoRepositorio productoRepositorio;
    private final MovimientoStockRepositorio movimientoStockRepositorio;
    private final MovimientoCajaRepositorio movimientoCajaRepositorio;
    private final SesionCajaRepositorio sesionCajaRepositorio;
    private final CajaServicio cajaServicio;
    private final ClienteRepositorio clienteRepositorio;

    @Transactional(readOnly = true)
    public DevolucionVentaDTO.Detalle consultar(Long ventaId) {
        Venta venta = ventaRepositorio.findById(ventaId)
                .orElseThrow(() -> new RecursoNoEncontradoExcepcion("No se encontró la venta"));
        var devoluciones = devolucionRepositorio.findByItemVentaVentaIdOrderById(ventaId);
        var items = venta.getItems().stream().map(item -> new DevolucionVentaDTO.Linea(
                item.getId(), item.getNombreProductoSnapshot(), item.getCantidad(), cantidadDevuelta(item, devoluciones)
        )).toList();
        boolean cajaAbierta = venta.getMetodoPago() == MetodoPago.EFECTIVO && venta.getEstado() == EstadoVenta.COMPLETADA
                && cajaOrigen(ventaId).filter(SesionCaja::isEstaAbierta).isPresent();
        return new DevolucionVentaDTO.Detalle(cajaAbierta, items, devoluciones.stream().map(this::aMovimiento).toList());
    }

    @Transactional
    public DevolucionVentaDTO.Movimiento registrar(Long ventaId, DevolucionVentaDTO solicitud, Usuario usuario) {
        Venta venta = ventaRepositorio.buscarParaAnular(ventaId)
                .orElseThrow(() -> new RecursoNoEncontradoExcepcion("No se encontró la venta"));
        var anterior = devolucionRepositorio.findByClaveIdempotencia(solicitud.claveIdempotencia());
        if (anterior.isPresent()) {
            DevolucionVenta registrada = anterior.get();
            if (!registrada.getItemVenta().getVenta().getId().equals(ventaId)
                    || !registrada.getItemVenta().getId().equals(solicitud.itemVentaId())
                    || registrada.getCantidad() != solicitud.cantidad()
                    || !registrada.getMotivo().equals(solicitud.motivo().trim())) {
                throw new ConflictoExcepcion("La referencia de devolución ya está en uso");
            }
            return aMovimiento(registrada);
        }
        if (venta.getMetodoPago() != MetodoPago.EFECTIVO || venta.getEstado() != EstadoVenta.COMPLETADA) {
            throw new ReglaNegocioExcepcion("Solo se pueden devolver productos de ventas completadas en efectivo");
        }
        ItemVenta item = venta.getItems().stream().filter(linea -> linea.getId().equals(solicitud.itemVentaId()))
                .findFirst().orElseThrow(() -> new ReglaNegocioExcepcion("El producto no pertenece a la venta"));
        var devoluciones = devolucionRepositorio.findByItemVentaVentaIdOrderById(ventaId);
        int devueltas = cantidadDevuelta(item, devoluciones);
        if (solicitud.cantidad() <= 0 || solicitud.cantidad() > item.getCantidad() - devueltas) {
            throw new ReglaNegocioExcepcion("La cantidad supera las unidades disponibles para devolver");
        }
        BigDecimal monto = calcularMonto(venta, item, devueltas, solicitud.cantidad());
        var producto = productoRepositorio.buscarParaActualizarStock(item.getProducto().getId())
                .orElseThrow(() -> new RecursoNoEncontradoExcepcion("No se encontró el producto para reintegrar"));
        var caja = cajaOrigen(ventaId).flatMap(origen -> sesionCajaRepositorio.buscarParaActualizar(origen.getId()))
                .filter(SesionCaja::isEstaAbierta)
                .orElseThrow(() -> new ReglaNegocioExcepcion("La caja de origen debe estar abierta para devolver la venta"));
        if (monto.signum() > 0 && (cajaServicio.calcularEfectivoEsperado(caja).compareTo(monto) < 0
                || caja.getTotalVentasCop().compareTo(monto) < 0 || caja.getTotalEfectivoCop().compareTo(monto) < 0)) {
            throw new ReglaNegocioExcepcion("La caja de origen no tiene efectivo suficiente para esta devolución");
        }

        var guardada = devolucionRepositorio.save(DevolucionVenta.builder()
                .itemVenta(item).sesionCaja(caja).registradoPor(usuario).claveIdempotencia(solicitud.claveIdempotencia())
                .cantidad(solicitud.cantidad()).montoCop(monto).motivo(solicitud.motivo().trim())
                .creadoEn(OffsetDateTime.now()).build());
        String descripcion = "Devolución #" + guardada.getId() + " de venta #" + ventaId + ": " + guardada.getMotivo();
        int stockAntes = producto.getStockActual();
        producto.setStockActual(stockAntes + solicitud.cantidad());
        movimientoStockRepositorio.save(MovimientoStock.builder()
                .producto(producto).tipoMovimiento(TipoMovimientoStock.DEVOLUCION_SALIDA)
                .cantidad(solicitud.cantidad()).stockAntes(stockAntes).stockDespues(producto.getStockActual())
                .notas(descripcion).build());
        if (monto.signum() > 0) {
            caja.setTotalVentasCop(caja.getTotalVentasCop().subtract(monto));
            caja.setTotalEfectivoCop(caja.getTotalEfectivoCop().subtract(monto));
            movimientoCajaRepositorio.save(MovimientoCaja.builder()
                    .sesion(caja).tipo(TipoMovimientoCaja.DEVOLUCION_VENTA).montoCop(monto)
                    .descripcion(descripcion).ventaId(ventaId).registradoPor(usuario).build());
            ajustarPuntos(venta, devoluciones, monto);
        }
        return aMovimiento(guardada);
    }

    private Optional<SesionCaja> cajaOrigen(Long ventaId) {
        return movimientoCajaRepositorio.findByVentaIdAndTipo(ventaId, TipoMovimientoCaja.VENTA)
                .map(MovimientoCaja::getSesion);
    }

    private int cantidadDevuelta(ItemVenta item, List<DevolucionVenta> devoluciones) {
        return devoluciones.stream().filter(d -> d.getItemVenta().getId().equals(item.getId()))
                .mapToInt(DevolucionVenta::getCantidad).sum();
    }

    private BigDecimal calcularMonto(Venta venta, ItemVenta item, int yaDevueltas, int cantidad) {
        if (venta.getSubtotalCop().signum() == 0) return BigDecimal.ZERO;
        BigDecimal anterior = venta.getItems().stream().sorted(Comparator.comparing(ItemVenta::getId))
                .takeWhile(linea -> !linea.getId().equals(item.getId()))
                .map(ItemVenta::getSubtotalCop).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal netoAnterior = anterior.multiply(venta.getTotalCop())
                .divide(venta.getSubtotalCop(), 2, RoundingMode.HALF_UP);
        BigDecimal netoAcumulado = anterior.add(item.getSubtotalCop()).multiply(venta.getTotalCop())
                .divide(venta.getSubtotalCop(), 2, RoundingMode.HALF_UP);
        BigDecimal netoLinea = netoAcumulado.subtract(netoAnterior);
        BigDecimal unidades = BigDecimal.valueOf(item.getCantidad());
        return netoLinea.multiply(BigDecimal.valueOf(yaDevueltas + cantidad)).divide(unidades, 2, RoundingMode.HALF_UP)
                .subtract(netoLinea.multiply(BigDecimal.valueOf(yaDevueltas)).divide(unidades, 2, RoundingMode.HALF_UP));
    }

    private void ajustarPuntos(Venta venta, List<DevolucionVenta> anteriores, BigDecimal monto) {
        if (venta.getCliente() == null || venta.getPuntosGanados() <= 0 || venta.getTotalCop().signum() <= 0) return;
        BigDecimal previo = anteriores.stream().map(DevolucionVenta::getMontoCop).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal puntos = BigDecimal.valueOf(venta.getPuntosGanados());
        int diferencia = previo.add(monto).multiply(puntos).divide(venta.getTotalCop(), 0, RoundingMode.DOWN).intValue()
                - previo.multiply(puntos).divide(venta.getTotalCop(), 0, RoundingMode.DOWN).intValue();
        var cliente = venta.getCliente();
        cliente.setSaldoPuntos(Math.max(0, cliente.getSaldoPuntos() - diferencia));
        clienteRepositorio.save(cliente);
    }

    private DevolucionVentaDTO.Movimiento aMovimiento(DevolucionVenta devolucion) {
        return new DevolucionVentaDTO.Movimiento(devolucion.getId(), devolucion.getItemVenta().getNombreProductoSnapshot(),
                devolucion.getCantidad(), devolucion.getMontoCop(), devolucion.getMotivo(), devolucion.getCreadoEn());
    }
}
