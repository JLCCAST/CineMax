package com.cinemax.reservas.eventos;

import com.cinemax.common.eventos.Ventas;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * Una cola por tipo de evento (el tipo del mensaje sale del parámetro del
 * listener). Lo que falla tras los reintentos pasa a la DLQ de su cola.
 */
@Configuration
public class EventosConfig {

    public static final String COLA_CONFIRMADAS = "reservas.ventas-confirmadas";
    public static final String COLA_ANULADAS = "reservas.ventas-anuladas";

    @Bean
    public Declarables topologiaVentas() {
        TopicExchange ventas = ExchangeBuilder.topicExchange(Ventas.EXCHANGE).durable(true).build();
        DirectExchange dlx = ExchangeBuilder.directExchange(Ventas.DLX).durable(true).build();
        List<org.springframework.amqp.core.Declarable> declaraciones = new ArrayList<>(List.of(ventas, dlx));
        declaraciones.addAll(cola(COLA_CONFIRMADAS, Ventas.CLAVE_CONFIRMADA, ventas, dlx));
        declaraciones.addAll(cola(COLA_ANULADAS, Ventas.CLAVE_ANULADA, ventas, dlx));
        return new Declarables(declaraciones);
    }

    private static List<org.springframework.amqp.core.Declarable> cola(String nombre, String clave,
                                                                     TopicExchange ventas, DirectExchange dlx) {
        Queue cola = QueueBuilder.durable(nombre).deadLetterExchange(Ventas.DLX).deadLetterRoutingKey(nombre).build();
        Queue dlq = QueueBuilder.durable(nombre + ".dlq").build();
        Binding entrada = BindingBuilder.bind(cola).to(ventas).with(clave);
        Binding fallidas = BindingBuilder.bind(dlq).to(dlx).with(nombre);
        return List.of(cola, dlq, entrada, fallidas);
    }

    @Bean
    public MessageConverter conversorJson(ObjectMapper json) {
        Jackson2JsonMessageConverter conversor = new Jackson2JsonMessageConverter(json);
        conversor.setAlwaysConvertToInferredType(true);
        return conversor;
    }
}
