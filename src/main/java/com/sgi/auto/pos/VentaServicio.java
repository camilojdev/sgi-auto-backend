package com.sgi.auto.pos;

import com.sgi.auto.caja.*;
import com.sgi.auto.usuarios.RolUsuario;
import com.sgi.auto.clientes.Cliente;
import com.sgi.auto.clientes.ClienteRepositorio;
import com.sgi.auto.clientes.CreditoRepositorio;
import com.sgi.auto.clientes.Credito;
import com.sgi.auto.clientes.PagoCredito;
import com.sgi.auto.clientes.PagoCreditoRepositorio;
import com.sgi.auto.compartido.ConflictoExcepcion;
import com.sgi.auto.compartido.GeneradorCodigoSeguro;
import com.sgi.auto.compartido.RecursoNoEncontradoExcepcion;
import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.inventario.MovimientoStock;
import com.sgi.auto.inventario.MovimientoStockRepositorio;
import com.sgi.auto.inventario.Producto;
import com.sgi.auto.inventario.ProductoRepositorio;
import com.sgi.auto.inventario.TipoMovimientoStock;
import com.sgi.auto.pos.dto.AnulacionDTO;
import com.sgi.auto.pos.dto.ResumenVentasHoyDTO;
import com.sgi.auto.pos.dto.VentaCrearDTO;
import com.sgi.auto.pos.dto.VentaRespuestaDTO;
import com.sgi.auto.usuarios.Usuario;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class VentaServicio {

    private final VentaRepositorio ventaRepositorio;
    private final ProductoRepositorio productoRepositorio;
    private final MovimientoStockRepositorio movimientoStockRepositorio;
    private final ClienteRepositorio clienteRepositorio;
    private final CajaServicio cajaServicio;
    private final CreditoRepositorio creditoRepositorio;
    private final PagoCreditoRepositorio pagoCreditoRepositorio;
    private final SesionCajaRepositorio sesionCajaRepositorio;
    private final MovimientoCajaRepositorio movimientoCajaRepositorio;
    private final DevolucionVentaRepositorio devolucionVentaRepositorio;

    // Regla de negocio: cada COP gastado = 1 punto
    private static final BigDecimal FACTOR_PUNTOS = BigDecimal.ONE;

    private static final int LONGITUD_CODIGO_SEGURO = 8;
    private static final ZoneOffset ZONA_CO = ZoneOffset.of("-05:00");

    @Transactional
    public VentaRespuestaDTO crear(VentaCrearDTO solicitud) {

        var ventaExistente = ventaRepositorio
                .findByClaveIdempotencia(solicitud.claveIdempotencia());
        if (ventaExistente.isPresent()) {
            log.info("Venta duplicada detectada por idempotencia: clave={}",
                    solicitud.claveIdempotencia());
            return aDTO(ventaExistente.get());
        }

        BigDecimal creditoMixto = solicitud.metodoPago() == MetodoPago.MIXTO
                && solicitud.montoCreditoCop() != null
                ? solicitud.montoCreditoCop() : BigDecimal.ZERO;
        if (creditoMixto.signum() < 0) {
            throw new ReglaNegocioExcepcion("El monto a crédito no puede ser negativo");
        }
        boolean requiereCliente = solicitud.metodoPago() == MetodoPago.CREDITO || creditoMixto.signum() > 0;
        if (requiereCliente && solicitud.clienteId() == null) {
            throw new ReglaNegocioExcepcion("Selecciona un cliente para registrar el monto a crédito");
        }

        Usuario usuarioActual = obtenerUsuarioAutenticado();
        boolean puedeEditarPrecios = usuarioActual != null
                && (usuarioActual.getRol() == RolUsuario.DUENO
                    || (usuarioActual.getRol() == RolUsuario.CAJERA && usuarioActual.isPuedeEditarPreciosPos()));

        Venta venta = new Venta();
        venta.setClaveIdempotencia(solicitud.claveIdempotencia());

        venta.setCodigoSeguro(generarCodigoSeguroUnico());

        venta.setMetodoPago(solicitud.metodoPago());
        venta.setEstado(EstadoVenta.COMPLETADA);
        venta.setDescuentoCop(
                solicitud.descuentoCop() != null
                        ? solicitud.descuentoCop()
                        : BigDecimal.ZERO);
        venta.setPuntosCanjeadosCop(
                solicitud.puntosCanjeadosCop() != null
                        ? solicitud.puntosCanjeadosCop()
                        : BigDecimal.ZERO);

        if (venta.getDescuentoCop().signum() < 0 || venta.getPuntosCanjeadosCop().signum() < 0) {
            throw new ReglaNegocioExcepcion("Los descuentos y puntos canjeados no pueden ser negativos");
        }
        if (venta.getDescuentoCop().signum() > 0 && !puedeEditarPrecios
                && (usuarioActual == null || usuarioActual.getRol() != RolUsuario.CAJERA
                    || !usuarioActual.isPuedeAplicarDescuento())) {
            throw new ReglaNegocioExcepcion("No tienes permiso para aplicar descuentos");
        }

        if (solicitud.clienteId() != null) {
            var clienteEncontrado = requiereCliente
                    ? clienteRepositorio.buscarParaVentaACredito(solicitud.clienteId())
                    : clienteRepositorio.findById(solicitud.clienteId());
            Cliente cliente = clienteEncontrado
                    .orElseThrow(() -> new RecursoNoEncontradoExcepcion(
                            "No se encontró el cliente con id: " + solicitud.clienteId()));
            venta.setCliente(cliente);
        } else {
            venta.setNombreClienteAnonimo(
                    solicitud.nombreClienteAnonimo() != null
                            ? solicitud.nombreClienteAnonimo()
                            : "Cliente general");
        }

        List<ItemVenta> items = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;

        for (VentaCrearDTO.ItemVentaDTO itemDTO : solicitud.items()) {
            Producto producto = productoRepositorio.findById(itemDTO.productoId())
                    .orElseThrow(() -> new RecursoNoEncontradoExcepcion(
                            "No se encontró el producto con id: " + itemDTO.productoId()));

            if (producto.getStockActual() < itemDTO.cantidad()) {
                throw new ReglaNegocioExcepcion(
                        "Stock insuficiente para el producto '" + producto.getNombre()
                                + "'. Stock actual: " + producto.getStockActual()
                                + ", solicitado: " + itemDTO.cantidad());
            }

            BigDecimal descuentoUnitario = itemDTO.descuentoUnitarioCop() != null
                    ? itemDTO.descuentoUnitarioCop()
                    : BigDecimal.ZERO;

            BigDecimal precioLista = producto.getPrecioVentaDetal();
            boolean precioEditado = itemDTO.precioUnitarioCop().compareTo(precioLista) != 0;
            String motivoAjuste = itemDTO.motivoAjustePrecio();
            if (precioEditado && (motivoAjuste == null || motivoAjuste.isBlank())) {
                throw new ReglaNegocioExcepcion("Verifica el precio de '" + producto.getNombre()
                        + "'. Si cambió en inventario, vuelve a agregar el producto. Para ajustar el precio, indica el motivo");
            }
            if (precioEditado && itemDTO.precioUnitarioCop().signum() <= 0) {
                throw new ReglaNegocioExcepcion("El precio editado debe ser mayor a cero");
            }
            if (precioEditado && !puedeEditarPrecios) {
                throw new ReglaNegocioExcepcion("No tienes permiso para editar precios en el POS");
            }
            if (descuentoUnitario.compareTo(itemDTO.precioUnitarioCop()) > 0
                    || (descuentoUnitario.signum() > 0 && !puedeEditarPrecios
                        && (usuarioActual == null || usuarioActual.getRol() != RolUsuario.CAJERA
                            || !usuarioActual.isPuedeAplicarDescuento()))) {
                throw new ReglaNegocioExcepcion("El descuento unitario no está permitido");
            }
            BigDecimal subtotalItem = itemDTO.precioUnitarioCop()
                    .subtract(descuentoUnitario)
                    .multiply(BigDecimal.valueOf(itemDTO.cantidad()));

            ItemVenta item = ItemVenta.builder()
                    .venta(venta)
                    .producto(producto)
                    .nombreProductoSnapshot(producto.getNombre())
                    .codigoProductoSnapshot(producto.getCodigo())
                    .cantidad(itemDTO.cantidad())
                    .precioUnitarioCop(itemDTO.precioUnitarioCop())
                    .precioListaCop(precioLista)
                    .motivoAjustePrecio(precioEditado ? motivoAjuste.strip() : null)
                    .descuentoUnitarioCop(descuentoUnitario)
                    .subtotalCop(subtotalItem)
                    .build();

            items.add(item);
            subtotal = subtotal.add(subtotalItem);

            int stockAntes = producto.getStockActual();
            producto.setStockActual(stockAntes - itemDTO.cantidad());
            productoRepositorio.save(producto);

            movimientoStockRepositorio.save(MovimientoStock.builder()
                    .producto(producto)
                    .tipoMovimiento(TipoMovimientoStock.VENTA)
                    .cantidad(itemDTO.cantidad())
                    .stockAntes(stockAntes)
                    .stockDespues(producto.getStockActual())
                    .costoUnitarioCop(itemDTO.precioUnitarioCop())
                    .notas("Venta POS - " + solicitud.claveIdempotencia())
                    .build());
        }

        venta.setItems(items);
        venta.setSubtotalCop(subtotal);

        BigDecimal total = subtotal
                .subtract(venta.getDescuentoCop())
                .subtract(venta.getPuntosCanjeadosCop());
        if (total.compareTo(BigDecimal.ZERO) < 0) total = BigDecimal.ZERO;
        venta.setTotalCop(total);

        BigDecimal montoEfectivo = solicitud.metodoPago() == MetodoPago.MIXTO && solicitud.montoEfectivoCop() != null
                ? solicitud.montoEfectivoCop() : BigDecimal.ZERO;
        BigDecimal montoTransferencia = solicitud.metodoPago() == MetodoPago.MIXTO && solicitud.montoTransferenciaCop() != null
                ? solicitud.montoTransferenciaCop() : BigDecimal.ZERO;
        BigDecimal montoCredito = solicitud.metodoPago() == MetodoPago.CREDITO ? total : creditoMixto;

        if (solicitud.metodoPago() == MetodoPago.EFECTIVO) {
            montoEfectivo = solicitud.montoPagadoCop() != null
                    ? solicitud.montoPagadoCop() : total;
        } else if (solicitud.metodoPago() == MetodoPago.TRANSFERENCIA) {
            montoTransferencia = total;
        }
        if (montoCredito.compareTo(total) > 0) {
            throw new ReglaNegocioExcepcion("El monto a crédito no puede superar el total de la venta");
        }
        if (montoEfectivo.signum() < 0 || montoTransferencia.signum() < 0) {
            throw new ReglaNegocioExcepcion("Los montos de pago no pueden ser negativos");
        }
        if (solicitud.metodoPago() == MetodoPago.EFECTIVO && montoEfectivo.compareTo(total) < 0) {
            throw new ReglaNegocioExcepcion("El efectivo recibido no cubre el total de la venta");
        }
        if (solicitud.metodoPago() == MetodoPago.MIXTO
                && montoEfectivo.add(montoTransferencia).add(montoCredito).compareTo(total) != 0) {
            throw new ReglaNegocioExcepcion("El desglose del pago mixto debe coincidir con el total de la venta");
        }

        venta.setMontoPagadoCop(montoEfectivo);
        venta.setMontoTransferenciaCop(montoTransferencia);
        venta.setMontoCreditoCop(montoCredito);
        venta.setVueltoCop(solicitud.metodoPago() == MetodoPago.EFECTIVO
                ? montoEfectivo.subtract(total) : BigDecimal.ZERO);

        if (venta.getCliente() != null) {
            int puntosGanados = total.multiply(FACTOR_PUNTOS).intValue();
            venta.setPuntosGanados(puntosGanados);
            Cliente cliente = venta.getCliente();
            cliente.setSaldoPuntos(cliente.getSaldoPuntos() + puntosGanados);
            clienteRepositorio.save(cliente);
        }

        venta.setVendedor(usuarioActual);
        Venta guardada = ventaRepositorio.save(venta);
        log.info("Venta creada: id={}, numeroVenta={}, total={}, items={}",
                guardada.getId(), guardada.getNumeroVenta(), guardada.getTotalCop(), items.size());

        final BigDecimal totalFinal = total;

        Long cajeraId = usuarioActual != null ? usuarioActual.getId() : null;

        cajaServicio.registrarIngresoPorVenta(cajeraId, totalFinal, guardada.getId(),
                montoEfectivo, montoTransferencia, montoCredito);

        if (montoCredito.signum() > 0) {
            Cliente cliente = venta.getCliente();
            Credito credito = creditoRepositorio.buscarActivoPorCliente(cliente.getId())
                    .orElseGet(() -> Credito.builder().cliente(cliente).montoTotalCop(BigDecimal.ZERO).build());
            credito.setMontoTotalCop(credito.getMontoTotalCop().add(montoCredito));
            cliente.setCreditoHabilitado(true);
            cliente.setCupoCreditoCop(credito.getMontoTotalCop());
            cliente.setSaldoCreditoCop(credito.getMontoTotalCop().subtract(credito.getMontoPagadoCop()));
            Credito actualizado = creditoRepositorio.save(credito);
            clienteRepositorio.save(cliente);

            pagoCreditoRepositorio.save(PagoCredito.builder()
                    .credito(actualizado)
                    .montoCop(montoCredito.negate())
                    .notas(notaCargoVenta(guardada.getId()))
                    .registradoPor(usuarioActual)
                    .build());
        }

        // numeroVenta lo rellena un trigger de PostgreSQL DESPUÉS del INSERT;
        // recargamos para que el DTO (y por lo tanto la factura) lo traigan.
        Venta ventaConNumero = ventaRepositorio.findById(guardada.getId()).orElse(guardada);
        return aDTO(ventaConNumero);
    }

    //Anula una venta y revierte el stock.
    @Transactional
    public VentaRespuestaDTO anular(Long ventaId, AnulacionDTO solicitud) {
        Venta venta = ventaRepositorio.buscarParaAnular(ventaId)
                .orElseThrow(() -> new RecursoNoEncontradoExcepcion(
                        "No se encontró la venta con id: " + ventaId));

        if (venta.getEstado() == EstadoVenta.ANULADA) {
            throw new ReglaNegocioExcepcion("La venta ya está anulada");
        }

        Usuario usuario = obtenerUsuarioAutenticado();
        if (!tienePermisoParaAnular(venta, usuario)) {
            throw new ReglaNegocioExcepcion("No tienes permiso para anular esta venta");
        }
        if (devolucionVentaRepositorio.existsByItemVentaVentaId(ventaId)) {
            throw new ReglaNegocioExcepcion("La venta tiene devoluciones registradas y no se puede anular");
        }
        boolean tieneCredito = tieneFinanciacion(venta);
        Credito credito = tieneCredito ? validarCreditoParaAnular(venta) : null;
        var cajaAbierta = tieneCredito ? Optional.<SesionCaja>empty()
                : sesionCajaRepositorio.buscarSesionAbiertaPorCajera(usuario.getId());
        if (usuario.getRol() == RolUsuario.CAJERA && cajaAbierta
                .filter(caja -> esCajaDeLaVenta(venta, caja)).isEmpty()) {
            throw new ReglaNegocioExcepcion("Solo puedes anular ventas registradas en tu caja abierta");
        }

        // Revertir stock de cada item
        for (ItemVenta item : venta.getItems()) {
            Producto producto = item.getProducto();
            int stockAntes = producto.getStockActual();
            producto.setStockActual(stockAntes + item.getCantidad());
            productoRepositorio.save(producto);

            movimientoStockRepositorio.save(MovimientoStock.builder()
                    .producto(producto)
                    .tipoMovimiento(TipoMovimientoStock.DEVOLUCION_SALIDA)
                    .cantidad(item.getCantidad())
                    .stockAntes(stockAntes)
                    .stockDespues(producto.getStockActual())
                    .notas("Anulación de venta #" + ventaId + ": " + solicitud.razon())
                    .build());
        }

        // Revertir puntos si aplica
        if (venta.getCliente() != null && venta.getPuntosGanados() > 0) {
            Cliente cliente = venta.getCliente();
            cliente.setSaldoPuntos(
                    Math.max(0, cliente.getSaldoPuntos() - venta.getPuntosGanados()));
            clienteRepositorio.save(cliente);
        }

        if (credito != null) {
            SesionCaja cajaOrigen = buscarCajaOrigenParaAnular(ventaId);
            if (cajaOrigen.getTotalVentasCop().compareTo(venta.getTotalCop()) < 0
                    || cajaOrigen.getTotalEfectivoCop().compareTo(venta.getMontoPagadoCop()) < 0
                    || cajaOrigen.getTotalTransferenciaCop().compareTo(venta.getMontoTransferenciaCop()) < 0
                    || cajaOrigen.getTotalCreditoCop().compareTo(venta.getMontoCreditoCop()) < 0) {
                throw new ReglaNegocioExcepcion("Los totales de la caja de origen no permiten revertir esta venta");
            }
            cajaAbierta = Optional.of(cajaOrigen);
            revertirCargoDeCredito(credito, venta, usuario);
        }

        cajaAbierta.ifPresent(sesion -> {
            sesion.setTotalVentasCop(
                    sesion.getTotalVentasCop().subtract(venta.getTotalCop())
                            .max(BigDecimal.ZERO));
            sesion.setTotalEfectivoCop(
                    sesion.getTotalEfectivoCop().subtract(venta.getMontoPagadoCop())
                            .max(BigDecimal.ZERO));
            sesion.setTotalTransferenciaCop(
                    sesion.getTotalTransferenciaCop().subtract(venta.getMontoTransferenciaCop())
                            .max(BigDecimal.ZERO));
            sesion.setTotalCreditoCop(
                    sesion.getTotalCreditoCop().subtract(venta.getMontoCreditoCop())
                            .max(BigDecimal.ZERO));

            movimientoCajaRepositorio.save(MovimientoCaja.builder()
                    .sesion(sesion)
                    .tipo(TipoMovimientoCaja.EGRESO_DUENO)
                    .montoCop(tieneCredito ? venta.getMontoPagadoCop().add(venta.getMontoTransferenciaCop())
                            : venta.getTotalCop())
                    .descripcion("Anulación venta #" + ventaId + " - " + solicitud.razon())
                    .ventaId(ventaId)
                    .registradoPor(usuario)
                    .build());

            sesionCajaRepositorio.save(sesion);
        });

        venta.setEstado(EstadoVenta.ANULADA);
        venta.setRazonAnulacion(solicitud.razon());
        venta.setAnuladaEn(OffsetDateTime.now());

        Venta anulada = ventaRepositorio.save(venta);
        log.info("Venta anulada: id={}, razón={}", ventaId, solicitud.razon());
        return aDTO(anulada);
    }

    private Credito validarCreditoParaAnular(Venta venta) {
        if (venta.getCliente() == null || venta.getMontoCreditoCop().signum() <= 0) {
            throw new ReglaNegocioExcepcion("No se encontró el cargo en cartera de esta venta");
        }

        Long clienteId = venta.getCliente().getId();
        clienteRepositorio.buscarParaVentaACredito(clienteId)
                .orElseThrow(() -> new ReglaNegocioExcepcion("No se encontró el cliente de esta venta"));
        Credito credito = creditoRepositorio.buscarActivoPorCliente(clienteId)
                .orElseThrow(() -> new ReglaNegocioExcepcion("La venta no tiene un cargo en una cartera activa"));
        BigDecimal financiado = venta.getMontoCreditoCop();
        if (!pagoCreditoRepositorio.existsByCreditoIdAndNotasAndMontoCop(
                credito.getId(), notaCargoVenta(venta.getId()), financiado.negate())) {
            throw new ReglaNegocioExcepcion("No se encontró el cargo en cartera de esta venta");
        }
        if (credito.getMontoPagadoCop().signum() > 0) {
            throw new ReglaNegocioExcepcion("No se puede anular: el crédito del cliente ya tiene abonos");
        }
        if (credito.getMontoTotalCop().compareTo(financiado) < 0) {
            throw new ReglaNegocioExcepcion("El saldo de cartera es menor que el cargo asociado a la venta");
        }
        return credito;
    }

    private SesionCaja buscarCajaOrigenParaAnular(Long ventaId) {
        Long sesionId = movimientoCajaRepositorio.findByVentaIdAndTipo(ventaId, TipoMovimientoCaja.VENTA)
                .map(movimiento -> movimiento.getSesion().getId())
                .orElseThrow(() -> new ReglaNegocioExcepcion("No se encontró la caja de origen de la venta"));
        return sesionCajaRepositorio.buscarParaActualizar(sesionId)
                .filter(SesionCaja::isEstaAbierta)
                .orElseThrow(() -> new ReglaNegocioExcepcion("La caja de origen debe estar abierta para anular la venta"));
    }

    private void revertirCargoDeCredito(Credito credito, Venta venta, Usuario usuario) {
        BigDecimal financiado = venta.getMontoCreditoCop();
        BigDecimal nuevoTotal = credito.getMontoTotalCop().subtract(financiado);
        credito.setMontoTotalCop(nuevoTotal);
        credito.getCliente().setCupoCreditoCop(nuevoTotal);
        credito.getCliente().setSaldoCreditoCop(nuevoTotal);
        creditoRepositorio.save(credito);
        clienteRepositorio.save(credito.getCliente());

        pagoCreditoRepositorio.save(PagoCredito.builder()
                .credito(credito)
                .montoCop(financiado)
                .metodoPago(PagoCredito.REVERSO_VENTA)
                .notas("Reversión de venta POS #" + venta.getId())
                .registradoPor(usuario)
                .build());
    }

    private String notaCargoVenta(Long ventaId) {
        return "DEUDA: Venta POS #" + ventaId;
    }

    //Obtiene una venta por su id.
    @Transactional(readOnly = true)
    public VentaRespuestaDTO obtenerPorId(Long id) {
        return aDTO(ventaRepositorio.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoExcepcion(
                        "No se encontró la venta con id: " + id)));
    }

    // Búsqueda por el código escaneado del código de barras de la factura.
    @Transactional(readOnly = true)
    public VentaRespuestaDTO obtenerPorCodigoSeguro(String codigoSeguro) {
        Venta venta = ventaRepositorio.findByCodigoSeguro(codigoSeguro)
                .orElseThrow(() -> new RecursoNoEncontradoExcepcion(
                        "No se encontró ninguna venta con ese código"));
        return aDTO(venta);
    }

    //Historial de ventas de un cliente.
    @Transactional(readOnly = true)
    public Page<VentaRespuestaDTO> ventasPorCliente(Long clienteId, Pageable pageable) {
        return ventaRepositorio.ventasPorCliente(clienteId, pageable)
                .map(this::aDTO);
    }

    //Ventas del día.
    @Transactional(readOnly = true)
    public Page<VentaRespuestaDTO> ventasDeHoy(Pageable pageable) {
        Usuario usuario = usuarioParaConsultarVentas();
        Long vendedorId = usuario.getRol() == RolUsuario.DUENO ? null : usuario.getId();
        OffsetDateTime inicioDia = LocalDate.now(ZONA_CO).atStartOfDay().atOffset(ZONA_CO);
        return ventaRepositorio.ventasDeHoy(inicioDia, inicioDia.plusDays(1), vendedorId, pageable).map(this::aDTO);
    }

    @Transactional(readOnly = true)
    public ResumenVentasHoyDTO resumirMisVentasDeHoy() {
        Usuario usuario = usuarioParaConsultarVentas();
        OffsetDateTime inicioDia = LocalDate.now(ZONA_CO).atStartOfDay().atOffset(ZONA_CO);
        return ventaRepositorio.resumirVentasDeVendedor(usuario.getId(), inicioDia, inicioDia.plusDays(1));
    }

    private Usuario usuarioParaConsultarVentas() {
        Usuario usuario = obtenerUsuarioAutenticado();
        if (usuario == null || usuario.getId() == null
                || (usuario.getRol() != RolUsuario.DUENO && usuario.getRol() != RolUsuario.CAJERA)) {
            throw new AccessDeniedException("No tienes permiso para consultar las ventas del día");
        }
        return usuario;
    }

    // ── Helpers privados ──────────────────────────────────────

    private String generarCodigoSeguroUnico() {
        String codigo;
        int intentos = 0;
        do {
            codigo = "VTA-" + GeneradorCodigoSeguro.generar(LONGITUD_CODIGO_SEGURO);
            if (++intentos > 5) {
                throw new IllegalStateException(
                        "No se pudo generar un código seguro único para la venta");
            }
        } while (ventaRepositorio.existsByCodigoSeguro(codigo));
        return codigo;
    }

    // ── Mapper manual ──

    private VentaRespuestaDTO aDTO(Venta venta) {
        String nombreCliente = venta.getCliente() != null
                ? venta.getCliente().getNombreCompleto()
                : venta.getNombreClienteAnonimo();

        List<VentaRespuestaDTO.ItemVentaRespuestaDTO> itemsDTO = venta.getItems()
                .stream()
                .map(item -> new VentaRespuestaDTO.ItemVentaRespuestaDTO(
                        item.getProducto() != null ? item.getProducto().getId() : null,
                        item.getNombreProductoSnapshot(),
                        item.getCodigoProductoSnapshot(),
                        item.getCantidad(),
                        item.getPrecioUnitarioCop(),
                        item.getSubtotalCop(),
                        item.getPrecioListaCop(),
                        item.getMotivoAjustePrecio()))
                .toList();

        return new VentaRespuestaDTO(
                venta.getId(),
                venta.getNumeroVenta(),
                venta.getCodigoSeguro(),
                venta.getClaveIdempotencia(),
                nombreCliente,
                venta.getMetodoPago(),
                venta.getEstado(),
                venta.getSubtotalCop(),
                venta.getDescuentoCop(),
                venta.getTotalCop(),
                venta.getMontoPagadoCop(),
                venta.getVueltoCop(),
                venta.getRazonAnulacion(),
                venta.getPuntosGanados(),
                itemsDTO,
                venta.getCreadoEn(),
                calcularPuedeAnular(venta));
    }

    private boolean calcularPuedeAnular(Venta venta) {
        Usuario usuario = obtenerUsuarioAutenticado();
        if (!tienePermisoParaAnular(venta, usuario)
                || devolucionVentaRepositorio.existsByItemVentaVentaId(venta.getId())) {
            return false;
        }
        return usuario.getRol() == RolUsuario.DUENO
                || sesionCajaRepositorio.buscarSesionAbiertaPorCajera(usuario.getId())
                        .filter(caja -> esCajaDeLaVenta(venta, caja)).isPresent();
    }

    private Usuario obtenerUsuarioAutenticado() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Usuario usuario
                ? usuario : null;
    }

    private boolean tienePermisoParaAnular(Venta venta, Usuario usuario) {
        if (usuario == null || venta.getEstado() != EstadoVenta.COMPLETADA) {
            return false;
        }
        return usuario.getRol() == RolUsuario.DUENO
                || (usuario.getRol() == RolUsuario.CAJERA
                    && usuario.isPuedeAnularVenta()
                    && venta.getVendedor() != null
                    && usuario.getId().equals(venta.getVendedor().getId())
                    && !tieneFinanciacion(venta));
    }

    private boolean tieneFinanciacion(Venta venta) {
        return venta.getMetodoPago() == MetodoPago.CREDITO || venta.getMontoCreditoCop().signum() > 0;
    }

    private boolean esCajaDeLaVenta(Venta venta, SesionCaja caja) {
        return movimientoCajaRepositorio.existsBySesionIdAndVentaIdAndTipo(
                caja.getId(), venta.getId(), TipoMovimientoCaja.VENTA);
    }
}
