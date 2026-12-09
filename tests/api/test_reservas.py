"""reservas-service: estado de cada butaca (libre, retenida, vendida) y mapa en vivo.

Una butaca elegida queda retenida 5 minutos en Redis para quien la eligió.
Facturación solo vende butacas retenidas por quien compra. VentaConfirmada las
marca como vendidas y VentaAnulada libera las que esa compra tenía apartadas.
El "otro usuario" de estas pruebas es el gerente de prueba.
"""

from __future__ import annotations

import json
import shutil
import subprocess
import time
import uuid
from datetime import date, datetime, timedelta, timezone

import httpx
import pytest
from websockets.exceptions import ConnectionClosed
from websockets.sync.client import connect

from support import publicar_evento, retener, retirar_funcion

GASEOSA = 1


@pytest.fixture(scope="module")
def funcion(api, staff_headers, movies) -> dict:
    response = api.post("/showtimes", headers=staff_headers, json={
        "showDate": (date.today() + timedelta(days=15)).isoformat(),
        "startTime": "17:10:00", "endTime": "19:30:00", "languageFormat": "Doblada",
        "baseTicketPrice": 20, "status": "Programada", "movieId": movies[0]["idMovie"], "idRoom": 4,
    })
    assert response.status_code == 201, response.text
    creada = response.json()
    yield creada
    retirar_funcion(api, staff_headers, creada)


def _ruta(funcion: dict, resto: str = "") -> str:
    return f"/reservas/funciones/{funcion['idShowtime']}{resto}"


def _mapa(api: httpx.Client, funcion: dict, headers: dict | None = None) -> dict:
    respuesta = api.get(_ruta(funcion, "/butacas"), headers=headers or {})
    assert respuesta.status_code == 200, respuesta.text
    return respuesta.json()


def _butacas(api: httpx.Client, funcion: dict, headers: dict | None = None) -> dict[int, dict]:
    return {b["idSeat"]: b for b in _mapa(api, funcion, headers)["butacas"]}


def _libres(api: httpx.Client, funcion: dict, cuantas: int) -> list[int]:
    libres = [i for i, b in _butacas(api, funcion).items() if b["estado"] == "LIBRE" and b["status"] == "ACTIVO"]
    assert len(libres) >= cuantas, "No quedan butacas libres en la función de prueba."
    return libres[:cuantas]


def _liberar_todas(api: httpx.Client, funcion: dict, headers: dict) -> None:
    api.delete(_ruta(funcion, "/retenciones"), headers=headers)


def _esperar_estado(api: httpx.Client, funcion: dict, id_seat: int, estado: str, timeout: float = 20.0) -> None:
    limite = time.monotonic() + timeout
    while time.monotonic() < limite:
        if _butacas(api, funcion)[id_seat]["estado"] == estado:
            return
        time.sleep(0.25)
    raise AssertionError(f"La butaca {id_seat} no llegó a {estado} en {timeout} s.")


def _compra(funcion: dict, id_seat: int, snacks: dict | None = None) -> dict:
    return {
        "idShowtime": funcion["idShowtime"],
        "asientosIds": [id_seat],
        "tickets": [{"categoryCode": "ADULTO", "cantidad": 1}],
        "snacks": [{"idSnack": s, "cantidad": n} for s, n in (snacks or {}).items()],
        "paymentMethod": "TARJETA",
    }


@pytest.fixture
def limpio(api, funcion, client_headers, staff_headers):
    """Cada prueba empieza y termina sin retenciones del cliente ni del gerente."""
    _liberar_todas(api, funcion, client_headers)
    _liberar_todas(api, funcion, staff_headers)
    yield
    _liberar_todas(api, funcion, client_headers)
    _liberar_todas(api, funcion, staff_headers)


# ---- Mapa y retenciones ---------------------------------------------------------

def test_el_mapa_es_publico_y_trae_todas_las_butacas_de_la_sala(api, funcion):
    mapa = _mapa(api, funcion)
    assert mapa["idShowtime"] == funcion["idShowtime"]
    assert len(mapa["butacas"]) == funcion["roomCapacity"]
    assert all(b["estado"] == "LIBRE" and b["mia"] is False for b in mapa["butacas"])
    assert mapa["misRetencionesVencen"] is None


def test_el_mapa_de_una_funcion_inexistente_responde_404(api):
    assert api.get("/reservas/funciones/000000000000000000000000/butacas").status_code == 404


def test_una_butaca_retenida_es_mia_para_mi_y_ocupada_para_los_demas(
        api, funcion, client_headers, staff_headers, limpio):
    butaca = _libres(api, funcion, 1)[0]

    retencion = retener(api, client_headers, funcion["idShowtime"], [butaca])

    vence = datetime.fromisoformat(retencion["vence"].replace("Z", "+00:00"))
    restante = (vence - datetime.now(timezone.utc)).total_seconds()
    assert 240 < restante <= 305
    mio = _mapa(api, funcion, client_headers)
    assert {b["idSeat"]: (b["estado"], b["mia"]) for b in mio["butacas"]}[butaca] == ("RETENIDA", True)
    assert mio["misRetencionesVencen"] is not None
    assert _butacas(api, funcion, staff_headers)[butaca]["mia"] is False
    assert _butacas(api, funcion)[butaca]["estado"] == "RETENIDA"


def test_otra_persona_no_puede_retener_una_butaca_retenida(api, funcion, client_headers, staff_headers, limpio):
    butaca = _libres(api, funcion, 1)[0]
    retener(api, client_headers, funcion["idShowtime"], [butaca])

    respuesta = api.post(_ruta(funcion, "/retenciones"), headers=staff_headers, json={"idSeats": [butaca]})

    assert respuesta.status_code == 409
    assert "otra persona" in respuesta.json()["message"]


def test_retener_varias_es_todo_o_nada(api, funcion, client_headers, staff_headers, limpio):
    tomada, libre = _libres(api, funcion, 2)
    retener(api, client_headers, funcion["idShowtime"], [tomada])

    respuesta = api.post(_ruta(funcion, "/retenciones"), headers=staff_headers, json={"idSeats": [libre, tomada]})

    assert respuesta.status_code == 409
    assert _butacas(api, funcion)[libre]["estado"] == "LIBRE"


def test_cada_uno_libera_solo_sus_butacas(api, funcion, client_headers, staff_headers, limpio):
    butaca = _libres(api, funcion, 1)[0]
    retener(api, client_headers, funcion["idShowtime"], [butaca])

    ajena = api.delete(_ruta(funcion, f"/retenciones/{butaca}"), headers=staff_headers)
    assert ajena.status_code == 200
    assert ajena.json()["liberadas"] == []
    assert _butacas(api, funcion)[butaca]["estado"] == "RETENIDA"

    propia = api.delete(_ruta(funcion, f"/retenciones/{butaca}"), headers=client_headers)
    assert propia.json()["liberadas"] == [butaca]
    assert _butacas(api, funcion)[butaca]["estado"] == "LIBRE"


def test_hay_un_maximo_de_butacas_retenidas_por_persona(api, funcion, client_headers, limpio):
    butacas = _libres(api, funcion, 11)
    retener(api, client_headers, funcion["idShowtime"], butacas[:10])

    respuesta = api.post(_ruta(funcion, "/retenciones"), headers=client_headers, json={"idSeats": [butacas[10]]})

    assert respuesta.status_code == 409
    assert "como máximo 10" in respuesta.json()["message"]


def test_una_butaca_de_otra_sala_no_se_retiene(api, funcion, client_headers, limpio):
    de_la_sala = set(_butacas(api, funcion))
    otra = next(i for i in range(1, 5000) if i not in de_la_sala)
    respuesta = api.post(_ruta(funcion, "/retenciones"), headers=client_headers, json={"idSeats": [otra]})
    assert respuesta.status_code == 400
    assert "no pertenece a la sala" in respuesta.json()["message"]


def test_retener_y_liberar_exigen_sesion(api, funcion):
    butaca = next(iter(_butacas(api, funcion)))
    assert api.post(_ruta(funcion, "/retenciones"), json={"idSeats": [butaca]}).status_code == 401
    assert api.delete(_ruta(funcion, f"/retenciones/{butaca}")).status_code == 401
    assert api.delete(_ruta(funcion, "/retenciones")).status_code == 401


# ---- Vencimiento ------------------------------------------------------------------

def _redis_cli(*argumentos: str) -> subprocess.CompletedProcess:
    return subprocess.run(["docker", "exec", "redis", "redis-cli", *argumentos],
                          capture_output=True, text=True, timeout=30)


@pytest.fixture
def redis_local():
    if shutil.which("docker") is None or _redis_cli("ping").stdout.strip() != "PONG":
        pytest.skip("No hay Docker o no existe el contenedor redis en este host.")


def test_la_retencion_vence_sola(api, funcion, client_headers, redis_local, limpio):
    """En vez de esperar 5 minutos, se acorta el TTL de la clave: el vencimiento es el de Redis."""
    butaca = _libres(api, funcion, 1)[0]
    retener(api, client_headers, funcion["idShowtime"], [butaca])

    assert _redis_cli("PEXPIRE", f"retencion:{funcion['idShowtime']}:{butaca}", "300").stdout.strip() == "1"

    _esperar_estado(api, funcion, butaca, "LIBRE", timeout=5)
    assert _butacas(api, funcion, client_headers)[butaca]["mia"] is False


# ---- Compra ---------------------------------------------------------------------

def test_sin_retener_la_butaca_no_se_puede_comprar(api, funcion, client_headers, limpio):
    butaca = _libres(api, funcion, 1)[0]
    respuesta = api.post("/sale-transactions", headers=client_headers, json=_compra(funcion, butaca))
    assert respuesta.status_code == 409
    assert "ya no están retenidas" in respuesta.json()["message"]


def test_no_se_puede_comprar_una_butaca_que_retiene_otra_persona(
        api, funcion, client_headers, staff_headers, limpio):
    butaca = _libres(api, funcion, 1)[0]
    retener(api, staff_headers, funcion["idShowtime"], [butaca])

    respuesta = api.post("/sale-transactions", headers=client_headers, json=_compra(funcion, butaca))

    assert respuesta.status_code == 409
    assert _butacas(api, funcion)[butaca]["estado"] == "RETENIDA"


def test_la_venta_marca_la_butaca_como_vendida(api, funcion, client_headers, staff_headers, limpio):
    butaca = _libres(api, funcion, 1)[0]
    retener(api, client_headers, funcion["idShowtime"], [butaca])

    compra = api.post("/sale-transactions", headers=client_headers, json=_compra(funcion, butaca))

    assert compra.status_code == 200, compra.text
    _esperar_estado(api, funcion, butaca, "VENDIDA")
    otra = api.post(_ruta(funcion, "/retenciones"), headers=staff_headers, json={"idSeats": [butaca]})
    assert otra.status_code == 409
    assert "ya fue vendida" in otra.json()["message"]


def test_si_la_compra_se_anula_la_butaca_se_libera(api, funcion, client_headers, limpio):
    butaca = _libres(api, funcion, 1)[0]
    retener(api, client_headers, funcion["idShowtime"], [butaca])
    stock = next(r["stock"] for r in api.get("/snack-venue-stock", headers=client_headers,
                                             params={"snackId": GASEOSA}).json()
                 if r["idVenue"] == funcion["idVenue"])

    respuesta = api.post("/sale-transactions", headers=client_headers,
                         json=_compra(funcion, butaca, {GASEOSA: stock + 1}))

    assert respuesta.status_code == 409, respuesta.text
    _esperar_estado(api, funcion, butaca, "LIBRE")


def test_una_venta_anulada_ajena_no_libera_una_retencion(api, rabbit, funcion, client_headers, settings, limpio):
    """VentaAnulada solo libera lo que esa compra tenía apartado (por idCompra)."""
    butaca = _libres(api, funcion, 1)[0]
    retener(api, client_headers, funcion["idShowtime"], [butaca])
    otra_compra = {
        "version": 1, "idEvento": str(uuid.uuid4()), "ocurridoEn": datetime.now(timezone.utc).isoformat(),
        "idCompra": str(uuid.uuid4()), "idUser": None, "email": settings.client_email,
        "idShowtime": funcion["idShowtime"], "idSeats": [butaca], "codigo": 409, "motivo": "prueba",
    }

    publicar_evento(rabbit, "venta.anulada", json.dumps(otra_compra), otra_compra["idEvento"])

    time.sleep(2)
    assert _butacas(api, funcion, client_headers)[butaca]["mia"] is True


# ---- Mapa en vivo (WebSocket a través del gateway) -------------------------------

def _url_ws(settings, funcion: dict | None) -> str:
    base = settings.base_url.replace("http://", "ws://").replace("https://", "wss://")
    return f"{base}/reservas/ws" + (f"?funcion={funcion['idShowtime']}" if funcion else "")


def _siguiente_aviso(ws, condicion, timeout: float = 10.0) -> dict:
    limite = time.monotonic() + timeout
    while True:
        restante = limite - time.monotonic()
        if restante <= 0:
            raise AssertionError("No llegó el aviso esperado por el WebSocket.")
        aviso = json.loads(ws.recv(timeout=restante))
        if condicion(aviso):
            return aviso


def test_quien_mira_la_sala_ve_cada_cambio_al_instante(
        api, settings, funcion, client_headers, staff_headers, redis_local, limpio):
    retenida, vencida, vendida = _libres(api, funcion, 3)
    with connect(_url_ws(settings, funcion), open_timeout=10) as ws:
        assert json.loads(ws.recv(timeout=10))["tipo"] == "conectado"

        retener(api, staff_headers, funcion["idShowtime"], [retenida])
        aviso = _siguiente_aviso(ws, lambda a: retenida in a.get("idSeats", []))
        assert aviso == {"tipo": "butacas", "idShowtime": funcion["idShowtime"],
                         "idSeats": [retenida], "estado": "RETENIDA"}

        api.delete(_ruta(funcion, f"/retenciones/{retenida}"), headers=staff_headers)
        assert _siguiente_aviso(ws, lambda a: retenida in a.get("idSeats", []))["estado"] == "LIBRE"

        retener(api, staff_headers, funcion["idShowtime"], [vencida])
        _siguiente_aviso(ws, lambda a: vencida in a.get("idSeats", []))
        _redis_cli("PEXPIRE", f"retencion:{funcion['idShowtime']}:{vencida}", "200")
        assert _siguiente_aviso(ws, lambda a: vencida in a.get("idSeats", []))["estado"] == "LIBRE"

        retener(api, client_headers, funcion["idShowtime"], [vendida])
        compra = api.post("/sale-transactions", headers=client_headers, json=_compra(funcion, vendida))
        assert compra.status_code == 200, compra.text
        assert _siguiente_aviso(ws, lambda a: vendida in a.get("idSeats", [])
                                and a["estado"] == "VENDIDA", timeout=20)["estado"] == "VENDIDA"


def test_el_websocket_sin_funcion_se_cierra(settings):
    with connect(_url_ws(settings, None), open_timeout=10) as ws:
        with pytest.raises(ConnectionClosed) as cierre:
            ws.recv(timeout=10)
    assert cierre.value.rcvd is not None and cierre.value.rcvd.code == 1008
