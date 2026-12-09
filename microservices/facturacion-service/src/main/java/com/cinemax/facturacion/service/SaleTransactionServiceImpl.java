package com.cinemax.facturacion.service;

import com.cinemax.common.eventos.VentaAnulada;
import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.common.eventos.Ventas;
import com.cinemax.facturacion.client.Circuitos;
import com.cinemax.facturacion.client.SucursalesClient;
import com.cinemax.facturacion.client.UsuariosClient;
import com.cinemax.facturacion.dto.external.RoomVenueDTO;
import com.cinemax.facturacion.dto.external.SaleContextDTO;
import com.cinemax.facturacion.dto.external.SeatDTO;
import com.cinemax.facturacion.dto.external.UserDTO;
import com.cinemax.facturacion.dto.external.VenueDTO;
import com.cinemax.facturacion.dto.request.SaleTransactionRequestDTO;
import com.cinemax.facturacion.dto.response.Pagina;
import com.cinemax.facturacion.dto.response.SaleTransactionHistoryDTO;
import com.cinemax.facturacion.dto.response.SaleTransactionResponseDTO;
import com.cinemax.facturacion.eventos.RegistroDeEventos;
import com.cinemax.facturacion.model.entity.SaleSnackDetail;
import com.cinemax.facturacion.model.entity.SaleTicketDetail;
import com.cinemax.facturacion.model.entity.SaleTransaction;
import com.cinemax.facturacion.model.entity.TransactionStatus;
import com.cinemax.facturacion.promociones.CotizacionService;
import com.cinemax.facturacion.promociones.CotizacionService.Cotizacion;
import com.cinemax.facturacion.promociones.CotizacionService.EntradaPedida;
import com.cinemax.facturacion.promociones.CotizacionService.LineaEntrada;
import com.cinemax.facturacion.promociones.CotizacionService.LineaSnack;
import com.cinemax.facturacion.promociones.CotizacionService.SnackPedido;
import com.cinemax.facturacion.repository.SaleSnackDetailRepository;
import com.cinemax.facturacion.repository.SaleTicketDetailRepository;
import com.cinemax.facturacion.repository.SaleTransactionRepository;
import com.cinemax.facturacion.repository.TransactionStatusRepository;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Slf4j
@Service
@RequiredArgsConstructor
public class SaleTransactionServiceImpl implements SaleTransactionService {

    private final SaleTransactionRepository saleTransactionRepository;
    private final SaleTicketDetailRepository saleTicketDetailRepository;
    private final SaleSnackDetailRepository saleSnackDetailRepository;
    private final TransactionStatusRepository transactionStatusRepository;
    private final CotizacionService cotizacionService;
    private final ReservasRemotas reservasRemotas;
    private final HistorialCompras historialCompras;
    private final Clock reloj;
    private final RegistroDeEventos eventos;
    private final TransactionTemplate transaccion;

    private final UsuariosClient usuariosClient;
    private final SucursalesClient sucursalesClient;
    private final Circuitos circuitos;

    // Lo que se sabe de la compra en curso, para anunciar VentaAnulada si falla.
    private static final class Compra {
        private final UUID idCompra = UUID.randomUUID();
        private Integer idUser;
        private String email;
        private String idShowtime;
        private List<Integer> seatIds = List.of();
        private boolean validada;
    }

    // La transacción se maneja aquí (y no con @Transactional) para saber por qué
    // falló: el motivo viaja en VentaAnulada, que se guarda cuando la venta ya se
    // deshizo y ReservasRemotas devolvió el stock.
    @Override
    public SaleTransactionResponseDTO createSaleTransaction(SaleTransactionRequestDTO request) {
        Compra compra = new Compra();
        try {
            return transaccion.execute(estado -> registrarCompra(request, compra));
        } catch (RuntimeException e) {
            if (compra.validada) {
                anunciarAnulacion(compra, e);
            }
            throw e;
        }
    }

    private SaleTransactionResponseDTO registrarCompra(SaleTransactionRequestDTO request, Compra compra) {
        UserDTO user = perfil();
        // Precios, promoción y descuentos los calcula el servidor.
        Cotizacion cotizacion = cotizacionService.cotizar(
                request.getIdShowtime(), request.getIdVenue(), entradasPedidas(request), snacksPedidos(request),
                request.getPromotionCode(), user);
        List<Integer> seatIds = butacasPedidas(request, cotizacion);
        Map<Integer, SeatDTO> butacas = validarButacas(cotizacion.contexto(), seatIds);
        verificarTotalEsperado(request.getTotalAmount(), cotizacion.total());
        Lugar lugar = lugar(cotizacion.contexto());

        // Las butacas tienen que estar retenidas por este usuario en reservas. Si lo
        // están, quedan apartadas para esta compra mientras se paga.
        if (!seatIds.isEmpty()) {
            reservasRemotas.verificarRetencion(cotizacion.contexto().getIdShowtime(), seatIds, user.getEmail(),
                    compra.idCompra);
        }

        // Desde aquí, si algo falla, la compra se anuncia como anulada.
        compra.idUser = user.getIdUser();
        compra.email = user.getEmail();
        compra.idShowtime = cotizacion.contexto().getIdShowtime();
        compra.seatIds = seatIds;
        compra.validada = true;

        SaleTransaction transaction = registrarVenta(compra.idCompra, user, request.getPaymentMethod(), cotizacion, lugar);
        registrarEntradas(transaction, request.getIdShowtime(), seatIds, butacas, cotizacion.entradas());
        registrarSnacks(transaction, cotizacion.snacks());

        // El stock va al final y es todo o nada. Si confitería lo rechaza, la venta
        // local se deshace (el evento del outbox también) y se anuncia VentaAnulada.
        reservasRemotas.descontarStock(cotizacion.contexto().getIdVenue(), cotizacion.snacks());
        eventos.ventaConfirmada(ventaConfirmada(transaction, user, cotizacion, seatIds, butacas));
        return respuesta(transaction, cotizacion);
    }

    private VentaConfirmada ventaConfirmada(SaleTransaction venta, UserDTO user, Cotizacion cotizacion,
                                            List<Integer> seatIds, Map<Integer, SeatDTO> butacas) {
        SaleContextDTO contexto = cotizacion.contexto();
        VentaConfirmada.Funcion funcion = contexto.getIdShowtime() == null ? null
                : new VentaConfirmada.Funcion(contexto.getIdShowtime(), venta.getMovieTitle(), venta.getShowDate(),
                        venta.getStartTime(), venta.getRoomName());
        List<VentaConfirmada.Butaca> entradas = IntStream.range(0, seatIds.size())
                .mapToObj(i -> new VentaConfirmada.Butaca(seatIds.get(i), codigo(butacas.get(seatIds.get(i))),
                        cotizacion.entradas().get(i).categoryCode()))
                .toList();
        List<VentaConfirmada.Snack> snacks = cotizacion.snacks().stream()
                .map(s -> new VentaConfirmada.Snack(s.idSnack(), s.nameSnack(), s.quantity()))
                .toList();
        return new VentaConfirmada(Ventas.VERSION, UUID.randomUUID(), Instant.now(reloj), venta.getIdCompra(),
                venta.getIdTransaction(), user.getIdUser(), user.getEmail(), user.getFirstName(),
                venta.getQrCodeData(), funcion, venta.getIdVenue(), venta.getVenueName(), entradas, snacks,
                venta.getSubtotal(), venta.getDiscountAmount(), venta.getTotalAmount(),
                cotizacion.promocion() != null ? cotizacion.promocion().getNamePromotion() : null,
                venta.getPaymentMethod());
    }

    private void anunciarAnulacion(Compra compra, RuntimeException causa) {
        try {
            eventos.ventaAnulada(new VentaAnulada(Ventas.VERSION, UUID.randomUUID(), Instant.now(reloj),
                    compra.idCompra, compra.idUser, compra.email, compra.idShowtime, compra.seatIds,
                    codigoDeError(causa), motivo(causa)));
        } catch (RuntimeException e) {
            log.error("La compra {} se deshizo, pero no se pudo guardar VentaAnulada: {}",
                    compra.idCompra, e.getMessage());
        }
    }

    // El mensaje que recibe el cliente, sin el "409 CONFLICT" que antepone getMessage().
    private static String motivo(RuntimeException e) {
        return e instanceof ResponseStatusException rechazo && rechazo.getReason() != null
                ? rechazo.getReason() : e.getMessage();
    }

    // El mismo código que recibe el cliente (ver ApiExceptionHandler y FeignExceptionHandler).
    private static int codigoDeError(RuntimeException e) {
        if (e instanceof ResponseStatusException rechazo) {
            return rechazo.getStatusCode().value();
        }
        if (e instanceof FeignException remoto) {
            return remoto.status() >= 400 ? remoto.status() : HttpStatus.SERVICE_UNAVAILABLE.value();
        }
        if (e instanceof CallNotPermittedException) {
            return HttpStatus.SERVICE_UNAVAILABLE.value();
        }
        if (e instanceof IllegalStateException || e instanceof IllegalArgumentException) {
            return HttpStatus.BAD_REQUEST.value();
        }
        return HttpStatus.INTERNAL_SERVER_ERROR.value();
    }

    private UserDTO perfil() {
        UserDTO user = circuitos.llamar("usuarios", usuariosClient::getProfile);
        if (user == null) {
            throw new IllegalStateException("Usuario no encontrado.");
        }
        return user;
    }

    private static List<EntradaPedida> entradasPedidas(SaleTransactionRequestDTO request) {
        return request.getTickets() == null ? List.of() : request.getTickets().stream()
                .map(t -> new EntradaPedida(t.getCategoryCode(), t.getCantidad() == null ? 0 : t.getCantidad()))
                .toList();
    }

    private static List<SnackPedido> snacksPedidos(SaleTransactionRequestDTO request) {
        return request.getSnacks() == null ? List.of() : request.getSnacks().stream()
                .map(s -> new SnackPedido(s.getIdSnack(), s.getCantidad() == null ? 0 : s.getCantidad()))
                .toList();
    }

    private static List<Integer> butacasPedidas(SaleTransactionRequestDTO request, Cotizacion cotizacion) {
        List<Integer> seatIds = request.getAsientosIds() != null ? request.getAsientosIds() : List.of();
        if (seatIds.size() != cotizacion.entradas().size()) {
            throw new IllegalStateException("La cantidad de tickets no coincide con los asientos seleccionados.");
        }
        if (new HashSet<>(seatIds).size() != seatIds.size()) {
            throw new IllegalStateException("Hay butacas repetidas en la compra.");
        }
        return seatIds;
    }

    // Que cada butaca sea de la sala de la función, esté activa y siga libre.
    // Si dos compras pasan esta validación a la vez, las separa la restricción
    // única de sale_ticket_detail (ver registrarEntradas).
    private Map<Integer, SeatDTO> validarButacas(SaleContextDTO contexto, List<Integer> seatIds) {
        if (seatIds.isEmpty()) {
            return Map.of();  // pedido solo de confitería
        }
        Map<Integer, SeatDTO> butacas = circuitos.llamar("sucursales", () -> sucursalesClient.getSeats(seatIds)).stream()
                .collect(Collectors.toMap(SeatDTO::getIdSeat, Function.identity()));
        for (Integer idSeat : seatIds) {
            SeatDTO seat = butacas.get(idSeat);
            if (seat == null || !Objects.equals(seat.getIdRoom(), contexto.getIdRoom())) {
                throw new IllegalStateException("La butaca " + idSeat + " no pertenece a la sala de esta función.");
            }
            if (!"ACTIVO".equals(seat.getStatus())) {
                throw new IllegalStateException("El asiento " + codigo(seat) + " no está disponible.");
            }
        }
        saleTicketDetailRepository.findByIdShowtimeAndIdSeatIn(contexto.getIdShowtime(), seatIds).stream()
                .findFirst()
                .ifPresent(vendida -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "El asiento " + codigo(butacas.get(vendida.getIdSeat())) + " ya fue reservado.");
                });
        return butacas;
    }

    private record Lugar(String sala, String sede) {}

    // Nombre de la sala y la sede, que la venta guarda. En un pedido solo de
    // confitería, además, se comprueba que la sede de recojo exista y atienda.
    private Lugar lugar(SaleContextDTO contexto) {
        if (contexto.getIdShowtime() != null) {
            RoomVenueDTO sala = circuitos.llamar("sucursales", () -> sucursalesClient.getRoomWithVenue(contexto.getIdRoom()));
            return new Lugar(sala.getNameRoom(), sala.getNameVenue());
        }
        try {
            VenueDTO sede = circuitos.llamar("sucursales", () -> sucursalesClient.getVenue(contexto.getIdVenue()));
            if (!"Activo".equals(sede.getStatus())) {
                throw new IllegalStateException("Esta sede no está atendiendo pedidos.");
            }
            return new Lugar(null, sede.getNameVenue());
        } catch (FeignException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sede no encontrada.");
        }
    }

    private static String codigo(SeatDTO seat) {
        return seat.getRowName() + seat.getColumnNumber();
    }

    // El cliente envía el total que vio; si cambió (otra promoción, otro precio), se le avisa.
    private static void verificarTotalEsperado(BigDecimal esperado, BigDecimal calculado) {
        if (esperado != null && esperado.compareTo(calculado) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El precio cambió: el total ahora es S/ " + calculado + ".");
        }
    }

    private SaleTransaction registrarVenta(UUID idCompra, UserDTO user, String paymentMethod, Cotizacion cotizacion,
                                           Lugar lugar) {
        SaleContextDTO contexto = cotizacion.contexto();
        boolean conFuncion = contexto.getIdShowtime() != null;
        TransactionStatus completado = transactionStatusRepository.findByNameStatus("COMPLETADO")
                .orElseThrow(() -> new IllegalStateException("Estado COMPLETADO no configurado."));
        String qrCodeData = "TXN-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();

        return saleTransactionRepository.save(SaleTransaction.builder()
                .idCompra(idCompra)
                .idUser(user.getIdUser())
                .promotion(cotizacion.promocion())
                .transactionStatus(completado)
                .subtotal(cotizacion.subtotal())
                .discountAmount(cotizacion.descuento())
                .totalAmount(cotizacion.total())
                .paymentMethod(paymentMethod)
                .paymentDate(LocalDateTime.now(reloj.withZone(ZoneOffset.UTC)))  // la base guarda UTC, como siempre
                .qrCodeData(qrCodeData)
                .idShowtime(contexto.getIdShowtime())
                .idVenue(contexto.getIdVenue())
                .movieTitle(contexto.getMovieTitle())
                .showDate(conFuncion ? contexto.getShowDate() : null)
                .startTime(conFuncion ? contexto.getStartTime() : null)
                .roomName(lugar.sala())
                .venueName(lugar.sede())
                .build());
    }

    // Si otra compra registró la misma butaca entre la validación y este punto,
    // la restricción única de la base lo rechaza (la segunda compra espera a que
    // la primera termine) y el cliente recibe un 409 en vez de un error interno.
    private void registrarEntradas(SaleTransaction transaction, String idShowtime, List<Integer> seatIds,
                                   Map<Integer, SeatDTO> butacas, List<LineaEntrada> entradas) {
        List<SaleTicketDetail> detalles = IntStream.range(0, seatIds.size())
                .mapToObj(i -> SaleTicketDetail.builder()
                        .saleTransaction(transaction)
                        .idShowtime(idShowtime)
                        .idSeat(seatIds.get(i))
                        .seatCode(codigo(butacas.get(seatIds.get(i))))
                        .fareCategory(entradas.get(i).categoryCode())
                        .ticketPrice(entradas.get(i).price())
                        .discountAmount(entradas.get(i).discount())
                        .isUsed(false)
                        .build())
                .toList();
        try {
            saleTicketDetailRepository.saveAllAndFlush(detalles);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Una de las butacas se acaba de vender. Elige otra.");
        }
    }

    // El stock se descuenta después, en confitería (ReservasRemotas.descontarStock).
    private void registrarSnacks(SaleTransaction transaction, List<LineaSnack> snacks) {
        saleSnackDetailRepository.saveAll(snacks.stream()
                .map(linea -> SaleSnackDetail.builder()
                        .saleTransaction(transaction)
                        .idSnack(linea.idSnack())
                        .snackName(linea.nameSnack())
                        .quantity(linea.quantity())
                        .unitPrice(linea.unitPrice())
                        .discountAmount(linea.discount())
                        .isDelivered(false)
                        .build())
                .toList());
    }

    private static SaleTransactionResponseDTO respuesta(SaleTransaction transaction, Cotizacion cotizacion) {
        return SaleTransactionResponseDTO.builder()
                .idTransaction(transaction.getIdTransaction())
                .qrCodeData(transaction.getQrCodeData())
                .message("Reserva confirmada exitosamente.")
                .subtotal(cotizacion.subtotal())
                .discountAmount(cotizacion.descuento())
                .totalAmount(cotizacion.total())
                .namePromotion(cotizacion.promocion() != null ? cotizacion.promocion().getNamePromotion() : null)
                .build();
    }

    @Override
    public Pagina<SaleTransactionHistoryDTO> getMyPurchases(int page, int size) {
        Page<SaleTransaction> ventas = saleTransactionRepository.findByIdUser(perfil().getIdUser(),
                Pagina.pedido(page, size, Sort.by(Sort.Direction.DESC, "paymentDate", "idTransaction")));
        return Pagina.de(ventas, historialCompras.armar(ventas.getContent()));
    }
}
