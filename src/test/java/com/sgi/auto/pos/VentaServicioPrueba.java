package com.sgi.auto.pos;

import com.sgi.auto.caja.CajaServicio;
import com.sgi.auto.caja.MovimientoCajaRepositorio;
import com.sgi.auto.caja.MovimientoCaja;
import com.sgi.auto.caja.SesionCaja;
import com.sgi.auto.caja.SesionCajaRepositorio;
import com.sgi.auto.caja.TipoMovimientoCaja;
import com.sgi.auto.clientes.Cliente;
import com.sgi.auto.clientes.ClienteRepositorio;
import com.sgi.auto.clientes.Credito;
import com.sgi.auto.clientes.CreditoRepositorio;
import com.sgi.auto.clientes.PagoCreditoRepositorio;
import com.sgi.auto.clientes.PagoCredito;
import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.inventario.MovimientoStockRepositorio;
import com.sgi.auto.inventario.Producto;
import com.sgi.auto.inventario.ProductoRepositorio;
import com.sgi.auto.pos.dto.AnulacionDTO;
import com.sgi.auto.pos.dto.ResumenVentasHoyDTO;
import com.sgi.auto.pos.dto.VentaCrearDTO;
import com.sgi.auto.pos.dto.VentaRespuestaDTO;
import com.sgi.auto.usuarios.RolUsuario;
import com.sgi.auto.usuarios.Usuario;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("VentaServicio — pruebas unitarias")
class VentaServicioPrueba {

    @Mock VentaRepositorio ventaRepositorio;
    @Mock DevolucionVentaRepositorio devolucionVentaRepositorio;
    @Mock ProductoRepositorio productoRepositorio;
    @Mock MovimientoStockRepositorio movimientoStockRepositorio;
    @Mock ClienteRepositorio clienteRepositorio;
    @Mock CreditoRepositorio creditoRepositorio;
    @Mock PagoCreditoRepositorio pagoCreditoRepositorio;
    @Mock CajaServicio cajaServicio;
    @Mock SesionCajaRepositorio sesionCajaRepositorio;
    @Mock MovimientoCajaRepositorio movimientoCajaRepositorio;

    @InjectMocks VentaServicio ventaServicio;

    private Producto productoPrueba;
    private VentaCrearDTO solicitudVenta;
    private String claveIdempotencia;

    @BeforeEach
    void configurar() {
        claveIdempotencia = UUID.randomUUID().toString();

        productoPrueba = new Producto();
        productoPrueba.setId(1L);
        productoPrueba.setNombre("Alternador 12V");
        productoPrueba.setCodigo("ALT-001");
        productoPrueba.setStockActual(10);
        productoPrueba.setPrecioVentaDetal(new BigDecimal("65000"));

        solicitudVenta = new VentaCrearDTO(
                claveIdempotencia,
                null,
                "Cliente general",
                MetodoPago.EFECTIVO,
                List.of(new VentaCrearDTO.ItemVentaDTO(
                        1L, 2,
                        new BigDecimal("65000"),
                        BigDecimal.ZERO, null)),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                new BigDecimal("150000"),
                null,
                null,
                null);
    }

    @Test
    @DisplayName("Crear venta exitosamente descuenta stock y registra movimiento")
    void crear_ventaValida_descuentaStockYRegistraMovimiento() {
        when(ventaRepositorio.findByClaveIdempotencia(claveIdempotencia))
                .thenReturn(Optional.empty());
        when(productoRepositorio.findById(1L))
                .thenReturn(Optional.of(productoPrueba));
        when(productoRepositorio.save(any())).thenReturn(productoPrueba);
        when(movimientoStockRepositorio.save(any())).thenReturn(new com.sgi.auto.inventario.MovimientoStock());

        Venta ventaGuardada = new Venta();
        ventaGuardada.setId(1L);
        ventaGuardada.setClaveIdempotencia(claveIdempotencia);
        ventaGuardada.setEstado(EstadoVenta.COMPLETADA);
        ventaGuardada.setMetodoPago(MetodoPago.EFECTIVO);
        ventaGuardada.setTotalCop(new BigDecimal("130000"));
        ventaGuardada.setSubtotalCop(new BigDecimal("130000"));
        ventaGuardada.setDescuentoCop(BigDecimal.ZERO);
        ventaGuardada.setMontoPagadoCop(new BigDecimal("150000"));
        ventaGuardada.setVueltoCop(new BigDecimal("20000"));
        ventaGuardada.setNombreClienteAnonimo("Cliente general");
        ventaGuardada.setItems(List.of());

        when(ventaRepositorio.save(any(Venta.class))).thenReturn(ventaGuardada);

        VentaRespuestaDTO resultado = ventaServicio.crear(solicitudVenta);

        assertThat(resultado.estado()).isEqualTo(EstadoVenta.COMPLETADA);
        assertThat(resultado.vueltoCop()).isEqualByComparingTo("20000");
        assertThat(productoPrueba.getStockActual()).isEqualTo(8);
        verify(movimientoStockRepositorio).save(any());
    }

    @Test
    void crear_precioEditadoPorCajeraAutorizada_usaElPrecioFinalParaLaVentaYCaja() {
        Usuario cajera = Usuario.builder().rol(RolUsuario.CAJERA).puedeEditarPreciosPos(true).build();
        cajera.setId(8L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(cajera, null));
        when(productoRepositorio.findById(1L)).thenReturn(Optional.of(productoPrueba));
        when(ventaRepositorio.save(any(Venta.class))).thenAnswer(invocacion -> {
            Venta venta = invocacion.getArgument(0);
            venta.setId(5L);
            return venta;
        });

        VentaRespuestaDTO resultado = ventaServicio.crear(solicitudConPrecioEditado());

        assertThat(resultado.totalCop()).isEqualByComparingTo("120000");
        assertThat(resultado.vueltoCop()).isEqualByComparingTo("30000");
        assertThat(resultado.items().getFirst().precioListaCop()).isEqualByComparingTo("65000");
        assertThat(resultado.items().getFirst().motivoAjustePrecio()).isEqualTo("Descuento acordado");
        assertThat(productoPrueba.getStockActual()).isEqualTo(8);
        assertThat(productoPrueba.getPrecioVentaDetal()).isEqualByComparingTo("65000");
        verify(cajaServicio).registrarIngresoPorVenta(eq(8L), eq(new BigDecimal("120000")),
                eq(5L), eq(new BigDecimal("150000")), eq(BigDecimal.ZERO), eq(BigDecimal.ZERO));
    }

    @Test
    void crear_precioEditadoPorCajeraSinPermiso_rechazaLaVenta() {
        Usuario cajera = Usuario.builder().rol(RolUsuario.CAJERA).build();
        cajera.setId(8L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(cajera, null));
        when(productoRepositorio.findById(1L)).thenReturn(Optional.of(productoPrueba));

        assertThatThrownBy(() -> ventaServicio.crear(solicitudConPrecioEditado()))
                .isInstanceOf(ReglaNegocioExcepcion.class)
                .hasMessageContaining("No tienes permiso para editar precios");
        assertThat(productoPrueba.getStockActual()).isEqualTo(10);
        verify(ventaRepositorio, never()).save(any());
        verifyNoInteractions(cajaServicio, movimientoStockRepositorio);
    }

    private VentaCrearDTO solicitudConPrecioEditado() {
        return new VentaCrearDTO(claveIdempotencia, null, "Cliente general", MetodoPago.EFECTIVO,
                List.of(new VentaCrearDTO.ItemVentaDTO(1L, 2, new BigDecimal("60000"), null, "Descuento acordado")),
                null, null, new BigDecimal("150000"), null, null, null);
    }

    @Test
    void crear_pagoMixto_sumaSoloElMontoFinanciadoAlCreditoActivo() {
        Cliente cliente = new Cliente();
        cliente.setId(2L);
        Credito credito = Credito.builder().cliente(cliente)
                .montoTotalCop(new BigDecimal("80000"))
                .montoPagadoCop(new BigDecimal("20000"))
                .build();
        when(clienteRepositorio.buscarParaVentaACredito(2L)).thenReturn(Optional.of(cliente));
        when(creditoRepositorio.buscarActivoPorCliente(2L)).thenReturn(Optional.of(credito));
        when(creditoRepositorio.save(credito)).thenReturn(credito);
        when(productoRepositorio.findById(1L)).thenReturn(Optional.of(productoPrueba));
        when(ventaRepositorio.save(any(Venta.class))).thenAnswer(invocacion -> {
            Venta guardada = invocacion.getArgument(0);
            guardada.setId(5L);
            return guardada;
        });
        VentaCrearDTO solicitud = new VentaCrearDTO(claveIdempotencia, 2L, null, MetodoPago.MIXTO,
                solicitudVenta.items(), null, null, null, new BigDecimal("90000"), null,
                new BigDecimal("40000"));

        ventaServicio.crear(solicitud);

        assertThat(credito.getMontoTotalCop()).isEqualByComparingTo("120000");
        assertThat(credito.getMontoPagadoCop()).isEqualByComparingTo("20000");
        assertThat(cliente.getSaldoCreditoCop()).isEqualByComparingTo("100000");
        verify(creditoRepositorio).save(credito);
        verify(pagoCreditoRepositorio).save(argThat(movimiento ->
                movimiento.getCredito() == credito
                        && movimiento.getMontoCop().compareTo(new BigDecimal("-40000")) == 0
                        && movimiento.getNotas().equals("DEUDA: Venta POS #5")));
    }

    @Test
    void crear_pagoMixtoConCreditoSinCliente_rechazaAntesDeModificarStock() {
        VentaCrearDTO solicitud = new VentaCrearDTO(claveIdempotencia, null, "Cliente general",
                MetodoPago.MIXTO, solicitudVenta.items(), null, null, null, new BigDecimal("90000"),
                null, new BigDecimal("40000"));

        assertThatThrownBy(() -> ventaServicio.crear(solicitud))
                .isInstanceOf(ReglaNegocioExcepcion.class)
                .hasMessageContaining("Selecciona un cliente");
        verifyNoInteractions(productoRepositorio, cajaServicio, creditoRepositorio);
        verify(ventaRepositorio, never()).save(any());
    }

    @Test
    @DisplayName("Venta con clave idempotencia duplicada retorna la venta existente")
    void crear_claveIdempotenciaDuplicada_retornaExistente() {
        Venta ventaExistente = new Venta();
        ventaExistente.setId(5L);
        ventaExistente.setClaveIdempotencia(claveIdempotencia);
        ventaExistente.setEstado(EstadoVenta.COMPLETADA);
        ventaExistente.setMetodoPago(MetodoPago.EFECTIVO);
        ventaExistente.setTotalCop(new BigDecimal("130000"));
        ventaExistente.setSubtotalCop(new BigDecimal("130000"));
        ventaExistente.setDescuentoCop(BigDecimal.ZERO);
        ventaExistente.setMontoPagadoCop(new BigDecimal("150000"));
        ventaExistente.setVueltoCop(new BigDecimal("20000"));
        ventaExistente.setNombreClienteAnonimo("Cliente general");
        ventaExistente.setItems(List.of());

        when(ventaRepositorio.findByClaveIdempotencia(claveIdempotencia))
                .thenReturn(Optional.of(ventaExistente));

        VentaRespuestaDTO resultado = ventaServicio.crear(solicitudVenta);

        assertThat(resultado.id()).isEqualTo(5L);
        verify(productoRepositorio, never()).findById(any());
        verify(ventaRepositorio, never()).save(any());
    }

    @Test
    @DisplayName("Venta con stock insuficiente lanza ReglaNegocioExcepcion")
    void crear_stockInsuficiente_lanzaReglaNegocio() {
        productoPrueba.setStockActual(1); // solo 1 en stock, pide 2

        when(ventaRepositorio.findByClaveIdempotencia(claveIdempotencia))
                .thenReturn(Optional.empty());
        when(productoRepositorio.findById(1L))
                .thenReturn(Optional.of(productoPrueba));

        assertThatThrownBy(() -> ventaServicio.crear(solicitudVenta))
                .isInstanceOf(ReglaNegocioExcepcion.class)
                .hasMessageContaining("Stock insuficiente");

        verify(ventaRepositorio, never()).save(any());
    }

    @Test
    @DisplayName("La cajera con permiso puede anular su venta de la caja abierta")
    void anular_ventaCompletada_revierteStock() {
        ItemVenta item = new ItemVenta();
        item.setProducto(productoPrueba);
        item.setCantidad(2);
        item.setPrecioUnitarioCop(new BigDecimal("65000"));
        item.setSubtotalCop(new BigDecimal("130000"));
        item.setNombreProductoSnapshot("Alternador 12V");
        item.setCodigoProductoSnapshot("ALT-001");

        Venta venta = new Venta();
        venta.setId(1L);
        Usuario cajera = autenticarCajera(true);
        venta.setVendedor(cajera);
        venta.setEstado(EstadoVenta.COMPLETADA);
        venta.setMetodoPago(MetodoPago.EFECTIVO);
        venta.setTotalCop(new BigDecimal("130000"));
        venta.setSubtotalCop(new BigDecimal("130000"));
        venta.setDescuentoCop(BigDecimal.ZERO);
        venta.setMontoPagadoCop(new BigDecimal("130000"));
        venta.setVueltoCop(BigDecimal.ZERO);
        venta.setItems(List.of(item));

        SesionCaja caja = SesionCaja.builder().cajera(cajera)
                .totalVentasCop(new BigDecimal("130000"))
                .totalEfectivoCop(new BigDecimal("130000"))
                .build();
        caja.setId(5L);
        when(sesionCajaRepositorio.buscarSesionAbiertaPorCajera(cajera.getId())).thenReturn(Optional.of(caja));
        when(movimientoCajaRepositorio.existsBySesionIdAndVentaIdAndTipo(5L, 1L, TipoMovimientoCaja.VENTA))
                .thenReturn(true);
        when(ventaRepositorio.buscarParaAnular(1L)).thenReturn(Optional.of(venta));
        when(productoRepositorio.save(any())).thenReturn(productoPrueba);
        when(movimientoStockRepositorio.save(any())).thenReturn(new com.sgi.auto.inventario.MovimientoStock());
        when(ventaRepositorio.save(any())).thenReturn(venta);

        ventaServicio.anular(1L, new AnulacionDTO("Error en la venta"));

        assertThat(productoPrueba.getStockActual()).isEqualTo(12); // 10 + 2 devueltos
        assertThat(venta.getEstado()).isEqualTo(EstadoVenta.ANULADA);
        assertThat(caja.getTotalEfectivoCop()).isEqualByComparingTo(BigDecimal.ZERO);
        verify(movimientoStockRepositorio).save(any());
        verify(movimientoCajaRepositorio).save(any());
    }

    @Test
    void anular_ventaMixtaSinAbonos_revierteSoloElCargoYLaCajaDeOrigen() {
        Usuario dueno = Usuario.builder().rol(RolUsuario.DUENO).build();
        dueno.setId(99L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(dueno, null));
        Cliente cliente = new Cliente();
        cliente.setId(2L);
        Credito credito = Credito.builder().cliente(cliente).montoTotalCop(new BigDecimal("60000")).build();
        credito.setId(7L);
        Venta venta = new Venta();
        venta.setId(1L);
        venta.setCliente(cliente);
        venta.setEstado(EstadoVenta.COMPLETADA);
        venta.setMetodoPago(MetodoPago.MIXTO);
        venta.setMontoCreditoCop(new BigDecimal("40000"));
        venta.setMontoPagadoCop(new BigDecimal("60000"));
        venta.setTotalCop(new BigDecimal("100000"));
        venta.setItems(List.of(ItemVenta.builder().producto(productoPrueba).cantidad(1).build()));
        SesionCaja origen = SesionCaja.builder()
                .totalEfectivoCop(new BigDecimal("60000"))
                .totalCreditoCop(new BigDecimal("40000"))
                .totalVentasCop(new BigDecimal("100000"))
                .build();
        origen.setId(5L);
        when(ventaRepositorio.buscarParaAnular(1L)).thenReturn(Optional.of(venta));
        when(clienteRepositorio.buscarParaVentaACredito(2L)).thenReturn(Optional.of(cliente));
        when(creditoRepositorio.buscarActivoPorCliente(2L)).thenReturn(Optional.of(credito));
        when(pagoCreditoRepositorio.existsByCreditoIdAndNotasAndMontoCop(7L,
                "DEUDA: Venta POS #1", new BigDecimal("-40000"))).thenReturn(true);
        when(movimientoCajaRepositorio.findByVentaIdAndTipo(1L, TipoMovimientoCaja.VENTA))
                .thenReturn(Optional.of(MovimientoCaja.builder().sesion(origen).build()));
        when(sesionCajaRepositorio.buscarParaActualizar(5L)).thenReturn(Optional.of(origen));
        when(ventaRepositorio.save(venta)).thenReturn(venta);

        ventaServicio.anular(1L, new AnulacionDTO("Venta de prueba"));

        assertThat(productoPrueba.getStockActual()).isEqualTo(11);
        assertThat(cliente.getSaldoCreditoCop()).isEqualByComparingTo("20000");
        assertThat(credito.getMontoPagadoCop()).isEqualByComparingTo("0");
        assertThat(origen.getTotalVentasCop()).isEqualByComparingTo("0");
        assertThat(origen.getTotalEfectivoCop()).isEqualByComparingTo("0");
        assertThat(origen.getTotalCreditoCop()).isEqualByComparingTo("0");
        verify(movimientoCajaRepositorio).save(argThat(m -> m.getSesion() == origen
                && m.getMontoCop().compareTo(new BigDecimal("60000")) == 0));
        verify(pagoCreditoRepositorio).save(argThat(m -> PagoCredito.REVERSO_VENTA.equals(m.getMetodoPago())
                && m.getMontoCop().compareTo(new BigDecimal("40000")) == 0));
        assertThatThrownBy(() -> ventaServicio.anular(1L, new AnulacionDTO("Reintento")))
                .isInstanceOf(ReglaNegocioExcepcion.class).hasMessageContaining("ya está anulada");
    }

    @Test
    void anular_ventaConAbonos_noModificaStockNiCaja() {
        Usuario dueno = Usuario.builder().rol(RolUsuario.DUENO).build();
        dueno.setId(99L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(dueno, null));
        Cliente cliente = new Cliente();
        cliente.setId(2L);
        Credito credito = Credito.builder().cliente(cliente)
                .montoTotalCop(new BigDecimal("40000")).montoPagadoCop(new BigDecimal("10000")).build();
        credito.setId(7L);
        Venta venta = new Venta();
        venta.setId(1L);
        venta.setCliente(cliente);
        venta.setEstado(EstadoVenta.COMPLETADA);
        venta.setMetodoPago(MetodoPago.CREDITO);
        venta.setMontoCreditoCop(new BigDecimal("40000"));
        when(ventaRepositorio.buscarParaAnular(1L)).thenReturn(Optional.of(venta));
        when(clienteRepositorio.buscarParaVentaACredito(2L)).thenReturn(Optional.of(cliente));
        when(creditoRepositorio.buscarActivoPorCliente(2L)).thenReturn(Optional.of(credito));
        when(pagoCreditoRepositorio.existsByCreditoIdAndNotasAndMontoCop(7L,
                "DEUDA: Venta POS #1", new BigDecimal("-40000"))).thenReturn(true);

        assertThatThrownBy(() -> ventaServicio.anular(1L, new AnulacionDTO("Venta de prueba")))
                .isInstanceOf(ReglaNegocioExcepcion.class).hasMessageContaining("ya tiene abonos");
        verifyNoInteractions(productoRepositorio, movimientoStockRepositorio, sesionCajaRepositorio, movimientoCajaRepositorio);
        verify(pagoCreditoRepositorio, never()).save(any());
    }

    @Test
    @DisplayName("Anular venta ya anulada lanza ReglaNegocioExcepcion")
    void anular_ventaYaAnulada_lanzaReglaNegocio() {
        Venta venta = new Venta();
        venta.setId(1L);
        venta.setEstado(EstadoVenta.ANULADA);

        when(ventaRepositorio.buscarParaAnular(1L)).thenReturn(Optional.of(venta));

        assertThatThrownBy(() ->
                ventaServicio.anular(1L, new AnulacionDTO("Intentar anular de nuevo")))
                .isInstanceOf(ReglaNegocioExcepcion.class)
                .hasMessageContaining("ya está anulada");
    }

    @Test
    void anular_ventaAjena_noModificaStockNiCaja() {
        autenticarCajera(true);
        Venta venta = new Venta();
        venta.setEstado(EstadoVenta.COMPLETADA);
        Usuario vendedor = Usuario.builder().rol(RolUsuario.CAJERA).build();
        vendedor.setId(10L);
        venta.setVendedor(vendedor);
        when(ventaRepositorio.buscarParaAnular(1L)).thenReturn(Optional.of(venta));

        assertThatThrownBy(() -> ventaServicio.anular(1L, new AnulacionDTO("Venta ajena")))
                .isInstanceOf(ReglaNegocioExcepcion.class)
                .hasMessageContaining("No tienes permiso");
        verifyNoInteractions(movimientoStockRepositorio, movimientoCajaRepositorio);
    }

    private Usuario autenticarCajera(boolean puedeAnularVenta) {
        Usuario cajera = Usuario.builder().rol(RolUsuario.CAJERA)
                .puedeAnularVenta(puedeAnularVenta).build();
        cajera.setId(9L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(cajera, null));
        return cajera;
    }

    @Test
    void ventasDeHoy_filtraPorCajeraYPermiteAlDuenoConsultarTodas() {
        Usuario cajera = autenticarCajera(false);
        var pagina = PageRequest.of(0, 20);
        when(ventaRepositorio.ventasDeHoy(any(), any(), eq(cajera.getId()), eq(pagina))).thenReturn(Page.empty());
        when(ventaRepositorio.ventasDeHoy(any(), any(), isNull(), eq(pagina))).thenReturn(Page.empty());

        ventaServicio.ventasDeHoy(pagina);
        Usuario dueno = Usuario.builder().rol(RolUsuario.DUENO).build();
        dueno.setId(99L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(dueno, null));
        ventaServicio.ventasDeHoy(pagina);

        verify(ventaRepositorio).ventasDeHoy(any(), any(), eq(cajera.getId()), eq(pagina));
        verify(ventaRepositorio).ventasDeHoy(any(), any(), isNull(), eq(pagina));
    }

    @Test
    void resumirMisVentasDeHoy_paraElDueno_consultaSoloSusVentas() {
        Usuario dueno = Usuario.builder().rol(RolUsuario.DUENO).build();
        dueno.setId(99L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(dueno, null));
        var resumen = new ResumenVentasHoyDTO(2L, new BigDecimal("30000"));
        when(ventaRepositorio.resumirVentasDeVendedor(eq(dueno.getId()), any(), any())).thenReturn(resumen);

        assertThat(ventaServicio.resumirMisVentasDeHoy()).isEqualTo(resumen);
    }

    @AfterEach
    void limpiarAutenticacion() {
        SecurityContextHolder.clearContext();
    }
}
