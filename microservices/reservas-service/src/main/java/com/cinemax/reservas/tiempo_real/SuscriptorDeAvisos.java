package com.cinemax.reservas.tiempo_real;

import com.cinemax.reservas.dto.MapaDeButacas.Estado;
import com.cinemax.reservas.service.Claves;
import com.cinemax.reservas.tiempo_real.AvisosDeButacas.Aviso;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Lo que esta réplica escucha de Redis para avisar a sus navegadores:
 * <ul>
 *   <li>el canal de cambios ({@link AvisosDeButacas#CANAL}), que publica
 *       cualquier réplica al retener, liberar o vender;</li>
 *   <li>las claves de retención que vencen solas (notify-keyspace-events Ex):
 *       la butaca vuelve a estar libre sin que nadie haga nada.</li>
 * </ul>
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class SuscriptorDeAvisos {

    private static final String VENCIDAS = "__keyevent@*__:expired";

    private final SesionesEnVivo sesiones;
    private final ObjectMapper json;

    @Bean
    public RedisMessageListenerContainer suscripcionesDeRedis(RedisConnectionFactory conexion) {
        RedisMessageListenerContainer contenedor = new RedisMessageListenerContainer();
        contenedor.setConnectionFactory(conexion);
        contenedor.addMessageListener(cambios(), new ChannelTopic(AvisosDeButacas.CANAL));
        contenedor.addMessageListener(vencidas(), new PatternTopic(VENCIDAS));
        return contenedor;
    }

    private MessageListener cambios() {
        return (Message mensaje, byte[] patron) -> {
            try {
                sesiones.enviar(json.readValue(mensaje.getBody(), Aviso.class));
            } catch (Exception e) {
                log.warn("Aviso de butacas ilegible: {}", e.getMessage());
            }
        };
    }

    private MessageListener vencidas() {
        return (Message mensaje, byte[] patron) -> Claves.leerRetencion(new String(mensaje.getBody(), StandardCharsets.UTF_8))
                .ifPresent(b -> sesiones.enviar(Aviso.de(b.idShowtime(), List.of(b.idSeat()), Estado.LIBRE)));
    }
}
