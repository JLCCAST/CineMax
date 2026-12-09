package com.cinemax.reservas.service;

import com.cinemax.reservas.client.FacturacionClient;
import com.cinemax.reservas.client.SucursalesClient.Butaca;
import com.cinemax.reservas.dto.MapaDeButacas;
import com.cinemax.reservas.dto.MapaDeButacas.Estado;
import com.cinemax.reservas.dto.Retencion;
import com.cinemax.reservas.dto.VerificacionDePago;
import com.cinemax.reservas.service.Salas.Sala;
import com.cinemax.reservas.tiempo_real.AvisosDeButacas;
import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Estado de las butacas de cada función, en Redis:
 * <ul>
 *   <li>retenida: una clave por butaca con TTL ({@code duracion-retencion}). Al
 *       vencer, la butaca vuelve a estar libre sola.</li>
 *   <li>vendida: un SET por función. Se carga una vez desde facturación y luego
 *       lo mantiene VentaConfirmada.</li>
 * </ul>
 * Cada operación que toca varias butacas es un script Lua: Redis lo ejecuta
 * de una vez, sin que otra operación se meta en medio.
 */
@Slf4j
@Service
public class Retenciones {

    private static final Duration VIGENCIA_DE_VENDIDAS = Duration.ofDays(30);

    private final StringRedisTemplate redis;
    private final Salas salas;
    private final FacturacionClient facturacion;
    private final AvisosDeButacas avisos;
    private final Clock reloj;
    private final Duration duracion;
    private final Duration minimaEnPago;
    private final int maximoPorUsuario;

    private final RedisScript<List> retener = script("retener", List.class);
    private final RedisScript<List> liberar = script("liberar", List.class);
    private final RedisScript<List> verificar = script("verificar", List.class);
    private final RedisScript<Long> vender = script("vender", Long.class);
    private final RedisScript<List> anular = script("anular", List.class);

    public Retenciones(StringRedisTemplate redis, Salas salas, FacturacionClient facturacion, AvisosDeButacas avisos,
                       Clock reloj,
                       @Value("${cinemax.reservas.duracion-retencion:PT5M}") Duration duracion,
                       @Value("${cinemax.reservas.duracion-minima-en-pago:PT2M}") Duration minimaEnPago,
                       @Value("${cinemax.reservas.maximo-por-usuario:10}") int maximoPorUsuario) {
        this.redis = redis;
        this.salas = salas;
        this.facturacion = facturacion;
        this.avisos = avisos;
        this.reloj = reloj;
        this.duracion = duracion;
        this.minimaEnPago = minimaEnPago;
        this.maximoPorUsuario = maximoPorUsuario;
    }

    // ---- Mapa ----------------------------------------------------------------

    public MapaDeButacas mapa(String idShowtime, String email) {
        Sala sala = salas.de(idShowtime);
        cargarVendidas(idShowtime);
        Set<String> vendidas = Objects.requireNonNullElse(redis.opsForSet().members(Claves.vendidas(idShowtime)), Set.of());
        List<Integer> ids = sala.butacas().stream().map(Butaca::idSeat).toList();
        List<String> valores = ids.isEmpty() ? List.of()
                : redis.opsForValue().multiGet(Claves.retenciones(idShowtime, ids));

        List<MapaDeButacas.Butaca> butacas = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            Butaca b = sala.butacas().get(i);
            String valor = valores == null ? null : valores.get(i);
            Estado estado = vendidas.contains(String.valueOf(b.idSeat())) ? Estado.VENDIDA
                    : valor != null ? Estado.RETENIDA : Estado.LIBRE;
            boolean mia = estado == Estado.RETENIDA && email != null && email.equals(Claves.duenio(valor));
            butacas.add(new MapaDeButacas.Butaca(b.idSeat(), b.rowName(), b.columnNumber(), b.status(),
                    b.nameSeatType(), estado, mia));
        }
        return new MapaDeButacas(idShowtime, butacas, email == null ? null : primerVencimiento(idShowtime, email));
    }

    private Instant primerVencimiento(String idShowtime, String email) {
        long ahora = reloj.millis();
        Set<TypedTuple<String>> mias = redis.opsForZSet()
                .rangeByScoreWithScores(Claves.retenidasPor(idShowtime, email), ahora, Double.MAX_VALUE, 0, 1);
        return mias == null || mias.isEmpty() ? null
                : Instant.ofEpochMilli(mias.iterator().next().getScore().longValue());
    }

    // ---- Retener y liberar (las pide el cliente) -------------------------------

    public Retencion retener(String idShowtime, List<Integer> idSeats, String email) {
        List<Integer> pedidas = sinRepetir(idSeats);
        Sala sala = salas.de(idShowtime);
        validarQueSeVende(sala);
        validarButacas(sala, pedidas);
        cargarVendidas(idShowtime);

        List<String> claves = Stream.concat(
                Stream.of(Claves.vendidas(idShowtime), Claves.retenidasPor(idShowtime, email)),
                Claves.retenciones(idShowtime, pedidas).stream()).toList();
        List<String> argumentos = Stream.concat(
                Stream.of(email, String.valueOf(duracion.toMillis()), String.valueOf(maximoPorUsuario)),
                pedidas.stream().map(String::valueOf)).toList();
        List<?> resultado = redis.execute(retener, claves, argumentos.toArray());

        String codigo = String.valueOf(resultado.get(0));
        String dato = String.valueOf(resultado.get(1));
        switch (codigo) {
            case "OK" -> {
                avisos.publicar(idShowtime, pedidas, Estado.RETENIDA);
                return new Retencion(idShowtime, pedidas, Instant.ofEpochMilli(Long.parseLong(dato)));
            }
            case "VENDIDA" -> throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La butaca " + codigo(sala, dato) + " ya fue vendida.");
            case "RETENIDA" -> throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La butaca " + codigo(sala, dato) + " la está eligiendo otra persona.");
            case "MAXIMO" -> throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Puedes retener como máximo " + dato + " butacas por función.");
            default -> throw new IllegalStateException("Respuesta inesperada de Redis: " + resultado);
        }
    }

    /** Libera las butacas indicadas, o todas las del usuario en la función si {@code idSeats} es nulo. */
    public List<Integer> liberar(String idShowtime, List<Integer> idSeats, String email) {
        String indice = Claves.retenidasPor(idShowtime, email);
        List<Integer> pedidas = idSeats != null ? sinRepetir(idSeats)
                : Objects.requireNonNullElse(redis.opsForZSet().range(indice, 0, -1), Set.<String>of()).stream()
                        .map(Integer::valueOf).toList();
        if (pedidas.isEmpty()) {
            return List.of();
        }
        List<String> claves = Stream.concat(Stream.of(indice), Claves.retenciones(idShowtime, pedidas).stream()).toList();
        List<String> argumentos = Stream.concat(Stream.of(email), pedidas.stream().map(String::valueOf)).toList();
        List<Integer> liberadas = enteros(redis.execute(liberar, claves, argumentos.toArray()));
        avisos.publicar(idShowtime, liberadas, Estado.LIBRE);
        return liberadas;
    }

    // ---- Facturación ------------------------------------------------------------

    public void verificarParaPago(VerificacionDePago pedido) {
        List<Integer> butacas = sinRepetir(pedido.idSeats());
        List<String> claves = Stream.concat(
                Stream.of(Claves.retenidasPor(pedido.idShowtime(), pedido.email())),
                Claves.retenciones(pedido.idShowtime(), butacas).stream()).toList();
        List<String> argumentos = Stream.concat(
                Stream.of(pedido.email(), pedido.idCompra().toString(), String.valueOf(minimaEnPago.toMillis())),
                butacas.stream().map(String::valueOf)).toList();
        List<?> resultado = redis.execute(verificar, claves, argumentos.toArray());
        if (!"OK".equals(String.valueOf(resultado.get(0)))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Tus butacas ya no están retenidas: vuelve a elegirlas.");
        }
    }

    // ---- Eventos ------------------------------------------------------------------

    /** VentaConfirmada: idempotente. Devuelve cuántas butacas no estaban marcadas como vendidas. */
    public long vender(String idShowtime, List<Integer> idSeats, String email) {
        List<String> claves = Stream.concat(
                Stream.of(Claves.vendidas(idShowtime), Claves.retenidasPor(idShowtime, email)),
                Claves.retenciones(idShowtime, idSeats).stream()).toList();
        List<String> argumentos = Stream.concat(Stream.of(String.valueOf(VIGENCIA_DE_VENDIDAS.toMillis())),
                idSeats.stream().map(String::valueOf)).toList();
        Long nuevas = redis.execute(vender, claves, argumentos.toArray());
        avisos.publicar(idShowtime, idSeats, Estado.VENDIDA);
        return nuevas == null ? 0 : nuevas;
    }

    /** VentaAnulada: libera solo lo que esa compra tenía marcado. */
    public List<Integer> anular(String idShowtime, List<Integer> idSeats, String email, UUID idCompra) {
        List<String> claves = Stream.concat(Stream.of(Claves.retenidasPor(idShowtime, email)),
                Claves.retenciones(idShowtime, idSeats).stream()).toList();
        List<String> argumentos = Stream.concat(Stream.of(idCompra.toString()),
                idSeats.stream().map(String::valueOf)).toList();
        List<Integer> liberadas = enteros(redis.execute(anular, claves, argumentos.toArray()));
        avisos.publicar(idShowtime, liberadas, Estado.LIBRE);
        return liberadas;
    }

    // ---- Apoyo --------------------------------------------------------------------

    // Las ventas anteriores a reservas (o lo que Redis haya perdido) se piden una
    // vez a facturación. Si llega VentaConfirmada mientras tanto, el SET hace la unión.
    private void cargarVendidas(String idShowtime) {
        if (Boolean.TRUE.equals(redis.hasKey(Claves.vendidasCargadas(idShowtime)))) {
            return;
        }
        List<Integer> vendidas;
        try {
            vendidas = facturacion.butacasVendidas(idShowtime);
        } catch (FeignException e) {
            log.warn("No se pudieron cargar las butacas vendidas de la función {}: {}", idShowtime, e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo cargar el estado de las butacas. Intenta de nuevo en unos segundos.");
        }
        if (!vendidas.isEmpty()) {
            redis.opsForSet().add(Claves.vendidas(idShowtime),
                    vendidas.stream().map(String::valueOf).toArray(String[]::new));
            redis.expire(Claves.vendidas(idShowtime), VIGENCIA_DE_VENDIDAS);
        }
        redis.opsForValue().set(Claves.vendidasCargadas(idShowtime), "1", VIGENCIA_DE_VENDIDAS);
    }

    private void validarQueSeVende(Sala sala) {
        var funcion = sala.funcion();
        boolean futura = funcion.showDate() != null && funcion.startTime() != null
                && LocalDateTime.of(funcion.showDate(), funcion.startTime()).isAfter(LocalDateTime.now(reloj));
        if (!"Programada".equals(funcion.status()) || !futura) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta función ya no está a la venta.");
        }
    }

    private static void validarButacas(Sala sala, List<Integer> pedidas) {
        Map<Integer, Butaca> deLaSala = sala.butacas().stream()
                .collect(Collectors.toMap(Butaca::idSeat, Function.identity()));
        for (Integer idSeat : pedidas) {
            Butaca butaca = deLaSala.get(idSeat);
            if (butaca == null) {
                throw new IllegalArgumentException("La butaca " + idSeat + " no pertenece a la sala de esta función.");
            }
            if (!"ACTIVO".equals(butaca.status())) {
                throw new IllegalArgumentException("La butaca " + codigo(butaca) + " no está disponible.");
            }
        }
    }

    private static String codigo(Sala sala, String idSeat) {
        return sala.butacas().stream()
                .filter(b -> String.valueOf(b.idSeat()).equals(idSeat))
                .findFirst().map(Retenciones::codigo).orElse(idSeat);
    }

    private static String codigo(Butaca butaca) {
        return butaca.rowName() + butaca.columnNumber();
    }

    private static List<Integer> sinRepetir(List<Integer> idSeats) {
        return new ArrayList<>(new LinkedHashSet<>(idSeats));
    }

    private static List<Integer> enteros(List<?> valores) {
        return valores == null ? List.of() : valores.stream().map(v -> Integer.valueOf(String.valueOf(v))).toList();
    }

    private static <T> RedisScript<T> script(String nombre, Class<T> tipo) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource("lua/" + nombre + ".lua")));
        script.setResultType(tipo);
        return script;
    }
}
