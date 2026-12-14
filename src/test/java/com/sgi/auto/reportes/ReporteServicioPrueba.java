package com.sgi.auto.reportes;

import com.sgi.auto.clientes.CreditoRepositorio;
import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.inventario.MovimientoStockRepositorio;
import com.sgi.auto.inventario.Producto;
import com.sgi.auto.inventario.ProductoRepositorio;
import com.sgi.auto.pos.MetodoPago;
import com.sgi.auto.pos.VentaRepositorio;
import com.sgi.auto.reportes.dto.ProductoReporteDTO;
import com.sgi.auto.reportes.dto.VentaReporteDTO;
import com.sgi.auto.taller.OrdenDeTrabajoRepositorio;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ReporteServicio — pruebas unitarias")
class ReporteServicioPrueba {

    @Mock VentaRepositorio ventaRepositorio;
    @Mock ProductoRepositorio productoRepositorio;
    @Mock OrdenDeTrabajoRepositorio otRepositorio;
    @Mock CreditoRepositorio creditoRepositorio;
    @Mock MovimientoStockRepositorio movimientoStockRepositorio;

    @InjectMocks ReporteServicio reporteServicio;

    private Producto productoPrueba;

    @BeforeEach
    void configurar() {
        productoPrueba = new Producto();
        productoPrueba.setId(1L);
        productoPrueba.setCodigo("ALT-001");
        productoPrueba.setNombre("Alternador 12V");
        productoPrueba.setStockActual(10);
        productoPrueba.setStockMinimo(3);
        productoPrueba.setPrecioVentaDetal(new BigDecimal("65000"));
        productoPrueba.setPrecioVentaMayor(new BigDecimal("60000"));
        productoPrueba.setEstaActivo(true);
    }

    @Test
    @DisplayName("Reporte de ventas pasa los filtros y los límites del día de Colombia al repositorio")
    void reporteVentas_filtroPorFecha_retornaVentasEnRango() {
        var venta = new VentaReporteDTO(1L, "V-001", "María López", "Juan García", MetodoPago.EFECTIVO,
                new BigDecimal("130000"), 2, OffsetDateTime.parse("2026-12-12T09:00:00-05:00"));
        var inicio = OffsetDateTime.parse("2026-12-12T00:00:00-05:00");
        var fin = inicio.plusDays(1);
        when(ventaRepositorio.consultarReporteVentas(inicio, fin, 7L, MetodoPago.EFECTIVO))
                .thenReturn(List.of(venta));

        List<VentaReporteDTO> resultado = reporteServicio.reporteVentas(
                inicio.toLocalDate(), inicio.toLocalDate(), 7L, MetodoPago.EFECTIVO);

        assertThat(resultado).containsExactly(venta);
    }

    @Test
    @DisplayName("Reporte de ventas rechaza un rango invertido")
    void reporteVentas_fechasInvertidas_noConsulta() {
        LocalDate hoy = LocalDate.of(2026, 12, 12);
        assertThatThrownBy(() -> reporteServicio.reporteVentas(hoy, hoy.minusDays(1), null, null))
                .isInstanceOf(ReglaNegocioExcepcion.class);
        verifyNoInteractions(ventaRepositorio);
    }

    @Test
    @DisplayName("Reporte de inventario incluye todos los productos activos")
    void reporteInventario_productosActivos_retornaTodos() {
        when(productoRepositorio.findAll()).thenReturn(List.of(productoPrueba));

        List<ProductoReporteDTO> resultado = reporteServicio.reporteInventario();

        assertThat(resultado).hasSize(1);
        assertThat(resultado.get(0).codigo()).isEqualTo("ALT-001");
        assertThat(resultado.get(0).stockBajo()).isFalse();
    }

    @Test
    @DisplayName("Reporte de inventario marca correctamente stock bajo mínimo")
    void reporteInventario_stockBajoMinimo_marcaAlerta() {
        productoPrueba.setStockActual(2);
        productoPrueba.setStockMinimo(5);
        when(productoRepositorio.findAll()).thenReturn(List.of(productoPrueba));

        List<ProductoReporteDTO> resultado = reporteServicio.reporteInventario();

        assertThat(resultado.get(0).stockBajo()).isTrue();
    }

    @Test
    @DisplayName("Exportar ventas a Excel genera bytes válidos")
    void exportarVentasExcel_conDatos_generaArchivoValido() throws IOException {
        List<VentaReporteDTO> ventas = List.of(
                new VentaReporteDTO(1L, "V-001", "María López", "Juan García", MetodoPago.EFECTIVO,
                        new BigDecimal("130000"), 2,
                        OffsetDateTime.now()));

        byte[] resultado = reporteServicio.exportarVentasExcel(ventas);

        try (var libro = new XSSFWorkbook(new ByteArrayInputStream(resultado))) {
            var hoja = libro.getSheet("Ventas");
            assertThat(hoja.getRow(1).getCell(0).getStringCellValue()).isEqualTo("V-001");
            assertThat(hoja.getRow(1).getCell(2).getStringCellValue()).isEqualTo("María López");
            assertThat(hoja.getRow(2).getCell(6).getNumericCellValue()).isEqualTo(130000);
        }
    }

    @Test
    @DisplayName("Exportar inventario a Excel genera bytes válidos")
    void exportarInventarioExcel_conDatos_generaArchivoValido() throws IOException {
        List<ProductoReporteDTO> productos = List.of(
                new ProductoReporteDTO("ALT-001", "Alternador 12V", "Eléctricos",
                        10, 3, new BigDecimal("65000"),
                        new BigDecimal("60000"), new BigDecimal("50.00"), false));

        byte[] resultado = reporteServicio.exportarInventarioExcel(productos);

        assertThat(resultado).isNotEmpty();
        assertThat(resultado[0]).isEqualTo((byte) 'P');
        assertThat(resultado[1]).isEqualTo((byte) 'K');
    }
}
