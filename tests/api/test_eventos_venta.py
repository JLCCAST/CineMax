"""Saga por eventos: outbox de facturación, RabbitMQ y consumidor de cartelera.

Facturación guarda cada venta junto con su evento (tabla outbox) y un
publicador lo manda al exchange cinemax.ventas. Para ver lo que se publica,
las pruebas crean una cola espía con la API de la consola de RabbitMQ
(127.0.0.1:15672) y la vinculan al exchange.
"""

from __future__ import annotations

import json
import shutil
import subprocess
import time
import uuid
from datetime import date, timedelta
from urllib.parse import quote

import httpx
import pytest

from support import esperar_contador_de_butacas, retirar_funcion

EXCHANGE = "cinemax.ventas"
COLA_CARTELERA = "cartelera.ventas-confirmadas"
DLQ_CARTELERA = f"{COLA_CARTELERA}.dlq"
GASEOSA = 1
SEDE_CONFITERIA = 1
VHOST = quote("/", safe="")


# ---- RabbitMQ ------------------------------------------------------------------

@pytest.fixture(scope="module")
def rabbit(settings):
    if not settings.rabbitmq_user or not settings.rabbitmq_password:
        pytest.skip("Faltan RABBITMQ_USER y RABBITMQ_PASSWORD en microservices/.env.")
    cliente = httpx.Client(base_url=settings.rabbitmq_api,
                           auth=(settings.rabbitmq_user, settings.rabbitmq_password), timeout=15.0)
    try:
        respuesta = cliente.get("/overview")
    except httpx.TransportError:
        pytest.skip(f"La consola de RabbitMQ no responde en {settings.rabbitmq_api}.")
    assert respuesta.status_code == 200, respuesta.text
    yield cliente
    cliente.close()


class ColaEspia:
    """Cola temporal vinculada al exchange de ventas con una clave.

    Es durable porque RabbitMQ 4 ya no permite colas transitorias no exclusivas;
    igual se borra al terminar la prueba o sola, tras 10 minutos sin uso (x-expires).
    """

    def __init__(self, rabbit: httpx.Client, clave: str):
        self.rabbit = rabbit
        self.nombre = f"zz-test-espia-{uuid.uuid4().hex[:8]}"
        creada = rabbit.put(f"/queues/{VHOST}/{self.nombre}",
                            json={"durable": True, "auto_delete": False, "arguments": {"x-expires": 600_000}})
        assert creada.status_code in (201, 204), creada.text
        vinculada = rabbit.post(f"/bindings/{VHOST}/e/{EXCHANGE}/q/{self.nombre}", json={"routing_key": clave})
        assert vinculada.status_code == 201, vinculada.text

    def leer(self) -> list[tuple[dict, dict]]:
        respuesta = self.rabbit.post(f"/queues/{VHOST}/{self.nombre}/get",
                                     json={"count": 100, "ackmode": "ack_requeue_false", "encoding": "auto"})
        assert respuesta.status_code == 200, respuesta.text
        return [(json.loads(m["payload"]), m["properties"]) for m in respuesta.json()]

    def esperar(self, condicion, timeout: float = 20.0) -> tuple[dict, dict]:
        limite = time.monotonic() + timeout
        while time.monotonic() < limite:
            for evento, propiedades in self.leer():
                if condicion(evento):
                    return evento, propiedades
            time.sleep(0.3)
        raise AssertionError(f"No llegó el evento esperado a {self.nombre} en {timeout} s.")

    def ninguno(self, condicion, durante: float = 3.0) -> None:
        limite = time.monotonic() + durante
        while time.monotonic() < limite:
            assert not any(condicion(evento) for evento, _ in self.leer())
            time.sleep(0.3)

    def borrar(self) -> None:
        self.rabbit.delete(f"/queues/{VHOST}/{self.nombre}")


@pytest.fixture
def espia(rabbit):
    colas: list[ColaEspia] = []

    def crear(clave: str) -> ColaEspia:
        cola = ColaEspia(rabbit, clave)
        colas.append(cola)
        return cola

    yield crear
    for cola in colas:
        cola.borrar()


def _publicar(rabbit: httpx.Client, clave: str, cuerpo: str, message_id: str) -> None:
    respuesta = rabbit.post(f"/exchanges/{VHOST}/{EXCHANGE}/publish", json={
        "properties": {"message_id": message_id, "content_type": "application/json", "delivery_mode": 2},
        "routing_key": clave,
        "payload": cuerpo,
        "payload_encoding": "string",
    })
    assert respuesta.status_code == 200, respuesta.text
    assert respuesta.json()["routed"] is True


# ---- Compra ----------------------------------------------------------------------

@pytest.fixture(scope="module")
def funcion(api, staff_headers, movies) -> dict:
    """Una función propia, para contar sus butacas sin interferencia de otras pruebas."""
    response = api.post("/showtimes", headers=staff_headers, json={
        "showDate": (date.today() + timedelta(days=13)).isoformat(),
        "startTime": "18:20:00",
        "endTime": "20:40:00",
        "languageFormat": "Subtitulada",
        "baseTicketPrice": 22,
        "status": "Programada",
        "movieId": movies[0]["idMovie"],
        "idRoom": 3,
    })
    assert response.status_code == 201, response.text
    creada = response.json()
    yield creada
    retirar_funcion(api, staff_headers, creada)


def _mapa(api: httpx.Client, funcion: dict) -> dict[int, dict]:
    seats = api.get(f"/availability/showtimes/{funcion['idShowtime']}/seats").json()
    return {s["idSeat"]: s for s in seats}


def _butaca_libre(api: httpx.Client, funcion: dict) -> dict:
    libres = [s for s in _mapa(api, funcion).values() if not s["isOccupied"] and s["status"] == "ACTIVO"]
    assert libres, "La función de prueba no tiene butacas libres."
    return libres[0]


def _compra(funcion: dict, id_seat: int, snacks: dict | None = None) -> dict:
    return {
        "idShowtime": funcion["idShowtime"],
        "asientosIds": [id_seat],
        "tickets": [{"categoryCode": "ADULTO", "cantidad": 1}],
        "snacks": [{"idSnack": s, "cantidad": n} for s, n in (snacks or {}).items()],
        "paymentMethod": "TARJETA",
    }


def _stock(api: httpx.Client, headers: dict, id_venue: int) -> int:
    rows = api.get("/snack-venue-stock", headers=headers, params={"snackId": GASEOSA}).json()
    return next(r["stock"] for r in rows if r["snackId"] == GASEOSA and r["idVenue"] == id_venue)


@pytest.fixture(scope="module")
def venta(api, client_headers, funcion, rabbit) -> dict:
    """Una compra con su VentaConfirmada, leída de una cola espía."""
    cola = ColaEspia(rabbit, "venta.confirmada")
    try:
        butaca = _butaca_libre(api, funcion)
        respuesta = api.post("/sale-transactions", headers=client_headers, json=_compra(funcion, butaca["idSeat"]))
        assert respuesta.status_code == 200, respuesta.text
        id_transaccion = respuesta.json()["idTransaction"]
        evento, propiedades = cola.esperar(lambda e: e.get("idTransaction") == id_transaccion)
        return {"respuesta": respuesta.json(), "butaca": butaca, "evento": evento, "propiedades": propiedades}
    finally:
        cola.borrar()


def test_una_compra_publica_venta_confirmada(venta, funcion, settings):
    evento, respuesta, butaca = venta["evento"], venta["respuesta"], venta["butaca"]
    assert evento["version"] == 1
    uuid.UUID(evento["idCompra"])
    assert evento["qrCodeData"] == respuesta["qrCodeData"]
    assert evento["total"] == pytest.approx(respuesta["totalAmount"])
    assert evento["email"] == settings.client_email
    assert evento["funcion"]["idShowtime"] == funcion["idShowtime"]
    assert evento["funcion"]["pelicula"] == funcion["movieTitle"]
    assert evento["idVenue"] == funcion["idVenue"]
    assert evento["butacas"] == [{
        "idSeat": butaca["idSeat"],
        "codigo": f"{butaca['rowLetter']}{butaca['columnNumber']}",
        "tarifa": "ADULTO",
    }]
    assert evento["snacks"] == []


def test_el_mensaje_es_persistente_y_lleva_el_id_del_evento(venta):
    propiedades = venta["propiedades"]
    assert propiedades["message_id"] == venta["evento"]["idEvento"]
    assert propiedades["type"] == "VentaConfirmada"
    assert propiedades["delivery_mode"] == 2
    assert propiedades["content_type"] == "application/json"


def test_cartelera_suma_la_venta_al_recibir_el_evento(api, funcion, venta):
    actual = esperar_contador_de_butacas(api, funcion)
    assert actual["availableSeats"] < actual["roomCapacity"]


def test_un_evento_repetido_no_se_suma_dos_veces(api, rabbit, funcion, venta):
    """El outbox entrega al menos una vez: cartelera descarta el duplicado por idCompra.

    Detrás del duplicado va una venta testigo de 1 butaca. La cola se procesa en
    orden, así que cuando la testigo aparece en el contador, el duplicado ya pasó.
    La testigo es inventada: solo existe en el contador de esta función de prueba.
    """
    antes = esperar_contador_de_butacas(api, funcion)["availableSeats"]

    duplicado = venta["evento"]
    _publicar(rabbit, "venta.confirmada", json.dumps(duplicado), duplicado["idEvento"])
    testigo = {**duplicado, "idEvento": str(uuid.uuid4()), "idCompra": str(uuid.uuid4()),
               "idTransaction": None}
    _publicar(rabbit, "venta.confirmada", json.dumps(testigo), testigo["idEvento"])

    limite = time.monotonic() + 20
    while time.monotonic() < limite:
        disponibles = api.get(f"/showtimes/{funcion['idShowtime']}").json()["availableSeats"]
        if disponibles != antes:
            break
        time.sleep(0.25)
    time.sleep(1)  # por si el duplicado sumara después (no debería)
    assert api.get(f"/showtimes/{funcion['idShowtime']}").json()["availableSeats"] == antes - 1


def test_un_mensaje_que_no_se_puede_leer_termina_en_la_dlq(rabbit):
    marca = f"zz-test-dlq-{uuid.uuid4().hex[:8]}"
    _publicar(rabbit, "venta.confirmada", f"esto no es JSON ({marca})", marca)

    limite = time.monotonic() + 30
    while time.monotonic() < limite:
        respuesta = rabbit.post(f"/queues/{VHOST}/{quote(DLQ_CARTELERA, safe='')}/get",
                                json={"count": 1000, "ackmode": "ack_requeue_true", "encoding": "auto"})
        assert respuesta.status_code == 200, respuesta.text
        if any(marca in m["payload"] for m in respuesta.json()):
            return
        time.sleep(0.5)
    raise AssertionError("El mensaje inválido no llegó a la DLQ de cartelera.")


def test_un_pedido_solo_de_confiteria_publica_venta_sin_funcion(api, client_headers, espia):
    cola = espia("venta.confirmada")
    respuesta = api.post("/sale-transactions", headers=client_headers, json={
        "idShowtime": None, "idVenue": SEDE_CONFITERIA, "asientosIds": [], "tickets": [],
        "snacks": [{"idSnack": GASEOSA, "cantidad": 1}], "paymentMethod": "YAPE"})
    assert respuesta.status_code == 200, respuesta.text

    evento, _ = cola.esperar(lambda e: e.get("idTransaction") == respuesta.json()["idTransaction"])
    assert evento["funcion"] is None
    assert evento["butacas"] == []
    assert evento["idVenue"] == SEDE_CONFITERIA
    assert evento["snacks"] == [{"idSnack": GASEOSA, "nombre": "Gaseosa Grande", "cantidad": 1}]


# ---- Compensación ----------------------------------------------------------------

def test_si_confiteria_rechaza_la_venta_se_deshace_y_se_publica_venta_anulada(
        api, client_headers, funcion, espia):
    anuladas = espia("venta.anulada")
    confirmadas = espia("venta.confirmada")
    butaca = _butaca_libre(api, funcion)
    stock = _stock(api, client_headers, funcion["idVenue"])
    compras_antes = api.get("/sale-transactions/my-purchases", headers=client_headers).json()["totalElements"]

    respuesta = api.post("/sale-transactions", headers=client_headers,
                         json=_compra(funcion, butaca["idSeat"], {GASEOSA: stock + 1}))

    assert respuesta.status_code == 409, respuesta.text
    assert "No hay stock suficiente" in respuesta.text
    evento, propiedades = anuladas.esperar(lambda e: butaca["idSeat"] in (e.get("idSeats") or []))
    assert propiedades["type"] == "VentaAnulada"
    assert evento["idShowtime"] == funcion["idShowtime"]
    assert evento["idSeats"] == [butaca["idSeat"]]
    assert evento["codigo"] == 409
    assert evento["motivo"].startswith("No hay stock suficiente")
    # Nada quedó a medias: ni venta, ni butaca ocupada, ni stock descontado, ni VentaConfirmada.
    assert api.get("/sale-transactions/my-purchases",
                   headers=client_headers).json()["totalElements"] == compras_antes
    assert _mapa(api, funcion)[butaca["idSeat"]]["isOccupied"] is False
    assert _stock(api, client_headers, funcion["idVenue"]) == stock
    confirmadas.ninguno(lambda e: e.get("idCompra") == evento["idCompra"])


def test_un_rechazo_antes_de_guardar_no_publica_venta_anulada(api, client_headers, funcion, espia):
    """Si el precio cambió, la compra ni empezó: no hay nada que anular."""
    anuladas = espia("venta.anulada")
    butaca = _butaca_libre(api, funcion)

    respuesta = api.post("/sale-transactions", headers=client_headers,
                         json={**_compra(funcion, butaca["idSeat"]), "totalAmount": 0.01})

    assert respuesta.status_code == 409, respuesta.text
    assert "El precio cambió" in respuesta.text
    anuladas.ninguno(lambda e: butaca["idSeat"] in (e.get("idSeats") or []))


# ---- RabbitMQ caído --------------------------------------------------------------

def _docker(*argumentos: str) -> subprocess.CompletedProcess:
    return subprocess.run(["docker", *argumentos], capture_output=True, text=True, timeout=120)


def _esperar_rabbitmq_sano(timeout: float = 120.0) -> None:
    limite = time.monotonic() + timeout
    while time.monotonic() < limite:
        estado = _docker("inspect", "-f", "{{.State.Health.Status}}", "rabbitmq").stdout.strip()
        if estado == "healthy":
            return
        time.sleep(1)
    raise AssertionError("RabbitMQ no volvió a estar sano.")


@pytest.mark.detiene_rabbitmq
def test_sin_rabbitmq_la_compra_sigue_y_el_evento_sale_al_volver(api, client_headers, staff_headers, movies):
    if shutil.which("docker") is None or _docker("inspect", "rabbitmq").returncode != 0:
        pytest.skip("No hay Docker o no existe el contenedor rabbitmq en este host.")

    creada = api.post("/showtimes", headers=staff_headers, json={
        "showDate": (date.today() + timedelta(days=14)).isoformat(),
        "startTime": "16:00:00", "endTime": "18:00:00", "languageFormat": "Doblada",
        "baseTicketPrice": 20, "status": "Programada", "movieId": movies[0]["idMovie"], "idRoom": 6,
    })
    assert creada.status_code == 201, creada.text
    funcion_propia = creada.json()
    try:
        assert _docker("stop", "rabbitmq").returncode == 0
        try:
            butaca = _butaca_libre(api, funcion_propia)
            respuesta = api.post("/sale-transactions", headers=client_headers,
                                 json=_compra(funcion_propia, butaca["idSeat"]))
            assert respuesta.status_code == 200, respuesta.text

            # El evento espera en el outbox: cartelera todavía no sabe de la venta...
            time.sleep(2)
            sin_sumar = api.get(f"/showtimes/{funcion_propia['idShowtime']}").json()
            assert sin_sumar["availableSeats"] == sin_sumar["roomCapacity"]
            # ...pero la función no se puede borrar: cartelera le pregunta a facturación.
            borrar = api.delete(f"/showtimes/{funcion_propia['idShowtime']}", headers=staff_headers)
            assert borrar.status_code == 409, borrar.text
        finally:
            _docker("start", "rabbitmq")
            _esperar_rabbitmq_sano()

        # Con RabbitMQ de vuelta, el publicador reintenta (la espera se duplica) y
        # cartelera suma la venta.
        actual = esperar_contador_de_butacas(api, funcion_propia, timeout=120)
        assert actual["availableSeats"] == actual["roomCapacity"] - 1
    finally:
        retirar_funcion(api, staff_headers, funcion_propia)
