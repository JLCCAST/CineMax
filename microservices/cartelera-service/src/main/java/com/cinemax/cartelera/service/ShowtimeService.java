package com.cinemax.cartelera.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.cinemax.cartelera.client.FacturacionClient;
import com.cinemax.cartelera.client.SucursalesClient;
import com.cinemax.cartelera.dto.SaleContextDTO;
import com.cinemax.cartelera.dto.ShowtimeRequestDTO;
import com.cinemax.cartelera.dto.ShowtimeResponseDTO;
import com.cinemax.cartelera.dto.ShowtimeSummaryDTO;
import com.cinemax.cartelera.dto.TicketFareDTO;
import com.cinemax.cartelera.dto.external.RoomVenueDTO;
import com.cinemax.cartelera.entity.Movie;
import com.cinemax.cartelera.entity.Showtime;
import com.cinemax.cartelera.repository.MovieRepository;
import com.cinemax.cartelera.repository.ShowtimeRepository;

import feign.FeignException;

@Service
public class ShowtimeService {

    private static final Logger log = LoggerFactory.getLogger(ShowtimeService.class);

    private static final Comparator<Showtime> POR_FECHA_Y_HORA = Comparator
            .comparing(Showtime::getShowDate, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Showtime::getStartTime, Comparator.nullsLast(Comparator.naturalOrder()));

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private SucursalesClient sucursalesClient;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private FacturacionClient facturacionClient;

    @Autowired
    private Clock reloj;

    public List<ShowtimeResponseDTO> findAll(String movieId, LocalDate showDate) {
        List<Showtime> showtimes;
        if (movieId != null && showDate != null) {
            showtimes = showtimeRepository.findByMovieIdAndShowDate(movieId, showDate);
        } else if (movieId != null) {
            showtimes = showtimeRepository.findByMovieId(movieId);
        } else if (showDate != null) {
            showtimes = showtimeRepository.findByShowDate(showDate);
        } else {
            showtimes = showtimeRepository.findAll();
        }
        return toResponseList(showtimes);
    }

    public List<ShowtimeResponseDTO> findByMovieId(String movieId) {
        return toResponseList(showtimeRepository.findByMovieId(movieId));
    }

    public List<ShowtimeResponseDTO> findByShowDate(LocalDate showDate) {
        return toResponseList(showtimeRepository.findByShowDate(showDate));
    }

    public List<ShowtimeResponseDTO> findByVenueAndDate(Integer idVenue, LocalDate showDate) {
        return toResponseList(showtimeRepository.findByIdVenueAndShowDate(idVenue, showDate));
    }

    public ShowtimeResponseDTO findById(String id) {
        return toResponseList(List.of(buscarFuncion(id))).get(0);
    }

    public ShowtimeSummaryDTO getSummary(String id) {
        Showtime showtime = buscarFuncion(id);
        Movie movie = movieRepository.findById(showtime.getMovieId()).orElse(null);
        RoomVenueDTO sala = buscarSalas(List.of(showtime)).get(showtime.getIdRoom());

        return ShowtimeSummaryDTO.builder()
                .idShowtime(showtime.getIdShowtime())
                .titleMovie(movie != null ? movie.getTitleMovie() : null)
                .posterUrl(movie != null ? movie.getPosterUrl() : null)
                .idRoom(showtime.getIdRoom())
                .nameRoom(sala != null ? sala.getNameRoom() : null)
                .idVenue(showtime.getIdVenue())
                .nameVenue(sala != null ? sala.getNameVenue() : null)
                .showDate(showtime.getShowDate())
                .startTime(showtime.getStartTime())
                .languageFormat(showtime.getLanguageFormat())
                .build();
    }

    public List<TicketFareDTO> getFares(String id) {
        BigDecimal base = buscarFuncion(id).getBaseTicketPrice();
        if (base == null) {
            throw new RuntimeException("La función no tiene precio base");
        }
        return List.of(
                new TicketFareDTO("ADULTO", "Adulto", base),
                new TicketFareDTO("NINO", "Niño", Tarifas.aplicar(base, Tarifas.NINO)),
                new TicketFareDTO("ADULTO_MAYOR", "Adulto Mayor", Tarifas.aplicar(base, Tarifas.REDUCIDA)),
                new TicketFareDTO("DISCAPACITADO", "Personas Discapacitadas", Tarifas.aplicar(base, Tarifas.REDUCIDA)));
    }

    public SaleContextDTO getSaleContext(String id) {
        Showtime showtime = buscarFuncion(id);
        Movie movie = movieRepository.findById(showtime.getMovieId()).orElse(null);
        return SaleContextDTO.builder()
                .idShowtime(showtime.getIdShowtime())
                .status(showtime.getStatus())
                .showDate(showtime.getShowDate())
                .startTime(showtime.getStartTime())
                .idRoom(showtime.getIdRoom())
                .idVenue(showtime.getIdVenue())
                .movieId(showtime.getMovieId())
                .movieTitle(movie != null ? movie.getTitleMovie() : null)
                .releaseDate(movie != null ? movie.getReleaseDate() : null)
                .fares(getFares(id))
                .build();
    }

    public ShowtimeResponseDTO create(ShowtimeRequestDTO dto) {
        movieRepository.findById(dto.getMovieId())
                .orElseThrow(() -> new RuntimeException("Película no encontrada con id: " + dto.getMovieId()));

        if (dto.getEndTime().isBefore(dto.getStartTime())) {
            throw new RuntimeException("La hora de fin no puede ser antes que la hora de inicio");
        }

        validarQueSeaFutura(dto.getShowDate(), dto.getStartTime());
        RoomVenueDTO sala = buscarSala(dto.getIdRoom());

        Showtime showtime = Showtime.builder()
                .showDate(dto.getShowDate())
                .startTime(dto.getStartTime())
                .endTime(dto.getEndTime())
                .languageFormat(dto.getLanguageFormat())
                .baseTicketPrice(dto.getBaseTicketPrice())
                // Sin dato, la función empieza con toda la sala disponible.
                .availableSeats(dto.getAvailableSeats() != null ? dto.getAvailableSeats() : sala.getCapacity())
                .status(dto.getStatus() != null ? dto.getStatus() : "Programada")
                .movieId(dto.getMovieId())
                .idRoom(sala.getIdRoom())
                .idVenue(sala.getIdVenue())
                .build();

        return toResponseList(List.of(showtimeRepository.save(showtime))).get(0);
    }

    public ShowtimeResponseDTO update(String id, ShowtimeRequestDTO dto) {
        Showtime showtime = buscarFuncion(id);

        if (dto.getMovieId() != null) {
            movieRepository.findById(dto.getMovieId())
                    .orElseThrow(() -> new RuntimeException("Película no encontrada con id: " + dto.getMovieId()));
            showtime.setMovieId(dto.getMovieId());
        }

        if (dto.getEndTime() != null && dto.getStartTime() != null
                && dto.getEndTime().isBefore(dto.getStartTime())) {
            throw new RuntimeException("La hora de fin no puede ser antes que la hora de inicio");
        }

        if (!Objects.equals(dto.getShowDate(), showtime.getShowDate())
                || !Objects.equals(dto.getStartTime(), showtime.getStartTime())) {
            validarQueSeaFutura(dto.getShowDate(), dto.getStartTime());
        }
        if (!Objects.equals(dto.getIdRoom(), showtime.getIdRoom()) && tieneVentas(showtime)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Esta función ya tiene entradas vendidas: no se puede cambiar de sala.");
        }

        showtime.setShowDate(dto.getShowDate());
        showtime.setStartTime(dto.getStartTime());
        showtime.setEndTime(dto.getEndTime());
        showtime.setLanguageFormat(dto.getLanguageFormat());
        showtime.setBaseTicketPrice(dto.getBaseTicketPrice());
        if (dto.getAvailableSeats() != null) {
            showtime.setAvailableSeats(dto.getAvailableSeats());
        }

        if (!dto.getIdRoom().equals(showtime.getIdRoom()) || showtime.getIdVenue() == null) {
            RoomVenueDTO sala = buscarSala(dto.getIdRoom());
            showtime.setIdRoom(sala.getIdRoom());
            showtime.setIdVenue(sala.getIdVenue());
        }

        if (dto.getStatus() != null) {
            showtime.setStatus(dto.getStatus());
        }

        guardarCambios(showtime, dto.getAvailableSeats() != null);
        return toResponseList(List.of(buscarFuncion(id))).get(0);
    }

    // Solo los campos que se editan. Un save() reemplazaría el documento entero y
    // podría borrar una venta que ConsumidorVentas sumó mientras tanto.
    private void guardarCambios(Showtime showtime, boolean conButacasDisponibles) {
        Update cambios = new Update()
                .set("showDate", showtime.getShowDate())
                .set("startTime", showtime.getStartTime())
                .set("endTime", showtime.getEndTime())
                .set("languageFormat", showtime.getLanguageFormat())
                .set("baseTicketPrice", showtime.getBaseTicketPrice())
                .set("status", showtime.getStatus())
                .set("movieId", showtime.getMovieId())
                .set("idRoom", showtime.getIdRoom())
                .set("idVenue", showtime.getIdVenue());
        if (conButacasDisponibles) {
            cambios.set("availableSeats", showtime.getAvailableSeats());
        }
        mongoTemplate.updateFirst(Query.query(Criteria.where("idShowtime").is(showtime.getIdShowtime())),
                cambios, Showtime.class);
    }

    public void delete(String id) {
        Showtime showtime = buscarFuncion(id);
        if (tieneVentas(showtime)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Esta función ya tiene entradas vendidas. En vez de borrarla, cámbiala a Cancelada.");
        }
        showtimeRepository.deleteById(id);
    }

    // soldSeats llega por eventos y puede ir atrasado: si dice 0, se confirma con
    // las ventas de facturación. Si facturación no responde, no se arriesga: 503.
    private boolean tieneVentas(Showtime showtime) {
        if (showtime.getSoldSeats() != null && showtime.getSoldSeats() > 0) {
            return true;
        }
        try {
            return facturacionClient.ventas(showtime.getIdShowtime()).entradasVendidas() > 0;
        } catch (FeignException e) {
            log.warn("No se pudo consultar las ventas de la función {}: {}", showtime.getIdShowtime(), e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo confirmar si la función tiene entradas vendidas. Intenta de nuevo en un momento.");
        }
    }

    // Fecha y hora de Lima (el contenedor corre en UTC).
    private void validarQueSeaFutura(LocalDate fecha, LocalTime hora) {
        if (fecha != null && hora != null && !LocalDateTime.of(fecha, hora).isAfter(LocalDateTime.now(reloj))) {
            throw new RuntimeException("La función tiene que empezar en una fecha y hora futuras.");
        }
    }

    public enum ResultadoVenta { SUMADA, REPETIDA }

    // Usado por ConsumidorVentas al recibir VentaConfirmada. Suma la venta y anota
    // su idCompra en una sola operación sobre el documento: si el mismo evento
    // llega dos veces, la segunda no encuentra el documento y no vuelve a sumar.
    // No pone tope: que no se venda de más lo asegura facturación con la
    // restricción única por función y butaca.
    public ResultadoVenta sumarVenta(String id, String idCompra, int cantidad) {
        if (cantidad <= 0) {
            throw new IllegalArgumentException("La venta no tiene butacas.");
        }
        if (sumarSiNoEstaAplicada(id, idCompra, cantidad)) {
            return ResultadoVenta.SUMADA;
        }
        Showtime showtime = showtimeRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Función no encontrada con id: " + id));
        if (showtime.getVentasAplicadas() != null && showtime.getVentasAplicadas().contains(idCompra)) {
            return ResultadoVenta.REPETIDA;
        }
        if (showtime.getAvailableSeats() == null && iniciarContador(showtime)
                && sumarSiNoEstaAplicada(id, idCompra, cantidad)) {
            return ResultadoVenta.SUMADA;
        }
        throw new IllegalStateException("No se pudo sumar la venta " + idCompra + " a la función " + id + ".");
    }

    private boolean sumarSiNoEstaAplicada(String id, String idCompra, int cantidad) {
        Query query = Query.query(Criteria.where("idShowtime").is(id)
                .and("availableSeats").ne(null)
                .and("ventasAplicadas").ne(idCompra));
        Update vender = new Update()
                .inc("availableSeats", -cantidad)
                .inc("soldSeats", cantidad)
                .addToSet("ventasAplicadas", idCompra);
        return mongoTemplate.updateFirst(query, vender, Showtime.class).getMatchedCount() == 1;
    }

    // Funciones creadas antes de que se guardara el contador: parten de la capacidad de la sala.
    private boolean iniciarContador(Showtime showtime) {
        if (showtime.getIdRoom() == null) {
            return false;
        }
        Query query = Query.query(Criteria.where("idShowtime").is(showtime.getIdShowtime()).and("availableSeats").is(null));
        mongoTemplate.updateFirst(query, Update.update("availableSeats", buscarSala(showtime.getIdRoom()).getCapacity()),
                Showtime.class);
        return true;
    }

    private Showtime buscarFuncion(String id) {
        return showtimeRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Función no encontrada con id: " + id));
    }

    private RoomVenueDTO buscarSala(Integer idRoom) {
        try {
            return sucursalesClient.getRoomWithVenue(idRoom);
        } catch (FeignException.NotFound e) {
            throw new RuntimeException("Sala no encontrada con id: " + idRoom);
        }
    }

    // Nombres de sala y sede para una lista de funciones, en una sola llamada.
    // Si sucursales no responde, la lista se devuelve sin esos nombres.
    private Map<Integer, RoomVenueDTO> buscarSalas(List<Showtime> showtimes) {
        List<Integer> ids = showtimes.stream()
                .map(Showtime::getIdRoom)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            return sucursalesClient.getRoomsWithVenue(ids).stream()
                    .collect(Collectors.toMap(RoomVenueDTO::getIdRoom, Function.identity()));
        } catch (FeignException e) {
            log.warn("No se pudieron obtener las salas {} de sucursales-service: {}", ids, e.getMessage());
            return Map.of();
        }
    }

    private List<ShowtimeResponseDTO> toResponseList(List<Showtime> showtimes) {
        List<String> movieIds = showtimes.stream().map(Showtime::getMovieId).filter(Objects::nonNull).distinct().toList();
        Map<String, Movie> movies = movieRepository.findAllById(movieIds).stream()
                .collect(Collectors.toMap(Movie::getIdMovie, Function.identity()));
        Map<Integer, RoomVenueDTO> salas = buscarSalas(showtimes);

        return showtimes.stream()
                .sorted(POR_FECHA_Y_HORA)
                .map(s -> toResponseDTO(s, movies.get(s.getMovieId()), salas.get(s.getIdRoom())))
                .toList();
    }

    private ShowtimeResponseDTO toResponseDTO(Showtime showtime, Movie movie, RoomVenueDTO sala) {
        return ShowtimeResponseDTO.builder()
                .idShowtime(showtime.getIdShowtime())
                .showDate(showtime.getShowDate())
                .startTime(showtime.getStartTime())
                .endTime(showtime.getEndTime())
                .languageFormat(showtime.getLanguageFormat())
                .baseTicketPrice(showtime.getBaseTicketPrice())
                .availableSeats(showtime.getAvailableSeats())
                .status(showtime.getStatus())
                .movieId(showtime.getMovieId())
                .movieTitle(movie != null ? movie.getTitleMovie() : null)
                .durationMinutes(movie != null ? movie.getDurationMinutes() : null)
                .idRoom(showtime.getIdRoom())
                .nameRoom(sala != null ? sala.getNameRoom() : null)
                .roomCapacity(sala != null ? sala.getCapacity() : null)
                .idVenue(showtime.getIdVenue())
                .nameVenue(sala != null ? sala.getNameVenue() : null)
                .build();
    }
}
