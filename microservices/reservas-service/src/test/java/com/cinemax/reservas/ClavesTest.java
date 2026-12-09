package com.cinemax.reservas;

import com.cinemax.reservas.service.Claves;
import com.cinemax.reservas.service.Claves.ButacaDeFuncion;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClavesTest {

    @Test
    void una_clave_de_retencion_se_lee_de_vuelta() {
        String clave = Claves.retencion("6b1898aeb8a61cdeb6d352e8", 45);
        assertEquals(Optional.of(new ButacaDeFuncion("6b1898aeb8a61cdeb6d352e8", 45)), Claves.leerRetencion(clave));
    }

    @Test
    void otras_claves_que_vencen_se_ignoran() {
        assertTrue(Claves.leerRetencion("vendidas:6b1898aeb8a61cdeb6d352e8").isEmpty());
        assertTrue(Claves.leerRetencion("retenidas:6b18:cliente@cinemax.test").isEmpty());
        assertTrue(Claves.leerRetencion("retencion:6b18:H1").isEmpty());
    }

    @Test
    void el_duenio_es_lo_que_va_antes_del_id_de_compra() {
        assertEquals("cliente@cinemax.test", Claves.duenio("cliente@cinemax.test"));
        assertEquals("cliente@cinemax.test", Claves.duenio("cliente@cinemax.test|0b5c4b0e-1f0a-4f63-9d34-35e6f1c2a111"));
    }
}
