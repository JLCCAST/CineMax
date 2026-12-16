"""Correo de compra: notificaciones-service consume VentaConfirmada y envía el
detalle con el código QR.

En local y en la CI los correos de compra van a Mailpit, que los expone en su
API (http://127.0.0.1:8025/api/v1). Si el .env manda esos correos a un SMTP
real (NOTIFICACIONES_MAIL_HOST distinto de mailpit), las pruebas se saltan.
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import time
import uuid
from datetime import date, datetime, timedelta, timezone
from urllib.parse import quote

import httpx
import pytest

from support import ENV_FILE, VHOST_RABBITMQ as VHOST, publicar_evento, read_env_file, retener, retirar_funcion

MAILPIT = "http://127.0.0.1:8025"
COLA = "notificaciones.ventas-confirmadas"
DLQ = f"{COLA}.dlq"
GASEOSA = 1
SEDE_CONFITERIA = 1


@pytest.fixture(scope="module")
def mailpit():
    host = os.environ.get("NOTIFICACIONES_MAIL_HOST") or read_env_file(ENV_FILE).get("NOTIFICACIONES_MAIL_HOST")
    if host and host != "mailpit":
        pytest.skip(f"Los correos de compra salen por {host}, no por Mailpit.")
    try:
        httpx.get(f"{MAILPIT}/api/v1/messages", timeout=5.0).raise_for_status()
    except httpx.HTTPError:
        pytest.skip("Mailpit no está disponible en 127.0.0.1:8025.")
    with httpx.Client(base_url=MAILPIT, timeout=10.0) as client:
        yield client


def _correos(mailpit: httpx.Client, consulta: str) -> list[dict]:
    respuesta = mailpit.get("/api/v1/search", params={"query": consulta})
    assert respuesta.status_code == 200, respuesta.text
    return respuesta.json()["messages"]


def _esperar_correo(mailpit: httpx.Client, consulta: str, timeout: float = 30.0) -> dict:
    """Espera el primer correo que coincide con la búsqueda y lo devuelve completo."""
    limite = time.monotonic() + timeout
    while time.monotonic() < limite:
        encontrados = _correos(mailpit, consulta)
        if encontrados:
            return mailpit.get(f"/api/v1/message/{encontrados[0]['ID']}").json()
        time.sleep(0.5)
    raise AssertionError(f"No llegó ningún correo para «{consulta}» en {timeout} s.")


def _correo_de_la_compra(mailpit: httpx.Client, email: str, codigo: str, timeout: float = 30.0) -> dict:
    return _esperar_correo(mailpit, f'to:{email} "{codigo}"', timeout)


def _qr_incrustado(mailpit: httpx.Client, correo: dict) -> bytes:
    partes = [p for p in correo["Inline"] if p["ContentID"] == "qr"]
    assert len(partes) == 1, correo["Inline"]
    assert partes[0]["ContentType"] == "image/png"
    imagen = mailpit.get(f"/api/v1/message/{correo['ID']}/part/{partes[0]['PartID']}")
    assert imagen.status_code == 200
    return imagen.content


# ---- Compras reales --------------------------------------------------------------

@pytest.fixture(scope="module")
def funcion(api, staff_headers, movies) -> dict:
    response = api.post("/showtimes", headers=staff_headers, json={
        "showDate": (date.today() + timedelta(days=16)).isoformat(),
        "startTime": "15:00:00",
        "endTime": "17:20:00",
        "languageFormat": "Subtitulada",
        "baseTicketPrice": 24,
        "status": "Programada",
        "movieId": movies[0]["idMovie"],
        "idRoom": 5,
    })
    assert response.status_code == 201, response.text
    creada = response.json()
    yield creada
    retirar_funcion(api, staff_headers, creada)


def _comprar_butaca(api: httpx.Client, headers: dict, funcion: dict) -> tuple[dict, dict]:
    butacas = api.get(f"/availability/showtimes/{funcion['idShowtime']}/seats").json()
    butaca = next(s for s in butacas if not s["isOccupied"] and s["status"] == "ACTIVO")
    retener(api, headers, funcion["idShowtime"], [butaca["idSeat"]])
    respuesta = api.post("/sale-transactions", headers=headers, json={
        "idShowtime": funcion["idShowtime"],
        "asientosIds": [butaca["idSeat"]],
        "tickets": [{"categoryCode": "ADULTO", "cantidad": 1}],
        "snacks": [],
        "paymentMethod": "TARJETA",
    })
    assert respuesta.status_code == 200, respuesta.text
    return respuesta.json(), butaca


def _comprar_confiteria(api: httpx.Client, headers: dict) -> dict:
    respuesta = api.post("/sale-transactions", headers=headers, json={
        "idShowtime": None, "idVenue": SEDE_CONFITERIA, "asientosIds": [], "tickets": [],
        "snacks": [{"idSnack": GASEOSA, "cantidad": 1}], "paymentMethod": "YAPE"})
    assert respuesta.status_code == 200, respuesta.text
    return respuesta.json()


def test_una_compra_envia_el_correo_con_el_qr(api, client_headers, settings, funcion, mailpit):
    compra, butaca = _comprar_butaca(api, client_headers, funcion)

    correo = _correo_de_la_compra(mailpit, settings.client_email, compra["qrCodeData"])

    assert [d["Address"] for d in correo["To"]] == [settings.client_email]
    assert correo["From"]["Name"] == "CineMax"
    assert correo["Subject"] == f"Tus entradas para {funcion['movieTitle']}"
    total = f"S/ {compra['totalAmount']:.2f}"
    for texto in (funcion["movieTitle"], f"Butaca {butaca['rowLetter']}{butaca['columnNumber']}", "Adulto",
                  total, "Tarjeta", compra["qrCodeData"], "cid:qr", "/profile?tab=compras"):
        assert texto in correo["HTML"], texto
    assert compra["qrCodeData"] in correo["Text"]
    assert _qr_incrustado(mailpit, correo).startswith(b"\x89PNG")


def test_un_pedido_solo_de_confiteria_tambien_recibe_correo(api, client_headers, settings, mailpit):
    compra = _comprar_confiteria(api, client_headers)

    correo = _correo_de_la_compra(mailpit, settings.client_email, compra["qrCodeData"])

    assert correo["Subject"] == "Tu pedido de confitería en CineMax"
    assert "Gaseosa Grande" in correo["HTML"]
    assert "Yape" in correo["HTML"]
    assert "Butaca" not in correo["HTML"]
    assert _qr_incrustado(mailpit, correo).startswith(b"\x89PNG")


# ---- Eventos publicados a mano ------------------------------------------------------

def _venta_sin_funcion(email: str) -> dict:
    """Una VentaConfirmada solo de confitería: cartelera y reservas la ignoran."""
    return {
        "version": 1, "idEvento": str(uuid.uuid4()),
        "ocurridoEn": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "idCompra": str(uuid.uuid4()), "idTransaction": None, "idUser": None, "email": email, "nombre": "Prueba",
        "qrCodeData": f"TXN-{uuid.uuid4().hex[:12].upper()}", "funcion": None, "idVenue": SEDE_CONFITERIA,
        "venueName": "Sede de prueba", "butacas": [],
        "snacks": [{"idSnack": GASEOSA, "nombre": "Gaseosa Grande", "cantidad": 1}],
        "subtotal": 12.5, "descuento": 0, "total": 12.5, "promocion": None, "metodoPago": "YAPE",
    }


def test_un_evento_repetido_no_manda_dos_correos(rabbit, mailpit):
    email = f"zz-notif-{uuid.uuid4().hex[:8]}@cinemax.test"
    venta = _venta_sin_funcion(email)
    cuerpo = json.dumps(venta)

    # El outbox entrega al menos una vez: el mismo evento puede llegar dos veces.
    publicar_evento(rabbit, "venta.confirmada", cuerpo, venta["idEvento"])
    publicar_evento(rabbit, "venta.confirmada", cuerpo, venta["idEvento"])

    _esperar_correo(mailpit, f"to:{email}")
    time.sleep(3)  # por si el duplicado saliera después (no debería)
    assert len(_correos(mailpit, f"to:{email}")) == 1


def test_un_mensaje_que_no_se_puede_leer_termina_en_la_dlq(rabbit):
    marca = f"zz-test-dlq-{uuid.uuid4().hex[:8]}"
    # Directo a la cola de notificaciones, por el exchange por defecto.
    publicado = rabbit.post(f"/exchanges/{VHOST}/amq.default/publish", json={
        "properties": {"message_id": marca, "content_type": "application/json", "delivery_mode": 2},
        "routing_key": COLA, "payload": f"esto no es JSON ({marca})", "payload_encoding": "string"})
    assert publicado.status_code == 200 and publicado.json()["routed"] is True, publicado.text

    limite = time.monotonic() + 30
    while time.monotonic() < limite:
        respuesta = rabbit.post(f"/queues/{VHOST}/{quote(DLQ, safe='')}/get",
                                json={"count": 1000, "ackmode": "ack_requeue_true", "encoding": "auto"})
        assert respuesta.status_code == 200, respuesta.text
        if any(marca in m["payload"] for m in respuesta.json()):
            return
        time.sleep(0.5)
    raise AssertionError("El mensaje inválido no llegó a la DLQ de notificaciones.")


# ---- Sin servidor de correo --------------------------------------------------------

def _docker(*argumentos: str) -> subprocess.CompletedProcess:
    return subprocess.run(["docker", *argumentos], capture_output=True, text=True, timeout=120)


def _esperar_mailpit(timeout: float = 60.0) -> None:
    limite = time.monotonic() + timeout
    while time.monotonic() < limite:
        try:
            if httpx.get(f"{MAILPIT}/api/v1/messages", timeout=2.0).status_code == 200:
                return
        except httpx.TransportError:
            pass
        time.sleep(0.5)
    raise AssertionError("Mailpit no volvió a responder.")


@pytest.mark.detiene_mailpit
def test_sin_servidor_de_correo_la_compra_sigue_y_el_correo_sale_al_volver(api, client_headers, settings, mailpit):
    if shutil.which("docker") is None or _docker("inspect", "mailpit").returncode != 0:
        pytest.skip("No hay Docker o no existe el contenedor mailpit en este host.")

    assert _docker("stop", "mailpit").returncode == 0
    try:
        compra = _comprar_confiteria(api, client_headers)
        # Más que el tiempo máximo de conexión (5 s): el primer envío falla y el
        # correo queda esperando en la bandeja.
        time.sleep(8)
    finally:
        _docker("start", "mailpit")
        _esperar_mailpit()

    # El envío se reintenta con una espera que se duplica (5 s, 10 s, 20 s...).
    correo = _correo_de_la_compra(mailpit, settings.client_email, compra["qrCodeData"], timeout=90)
    assert correo["Subject"] == "Tu pedido de confitería en CineMax"
