"""Superficie expuesta: qué se puede alcanzar sin pasar por el gateway.

Modelo de acceso (ServiceAccessFilter, en common-library):

- La API pública de cada servicio (/api/**) solo acepta peticiones del gateway,
  que se identifica con un secreto, o de otro servicio.
- /internal/** solo acepta peticiones de otro servicio, que se identifica con el
  token de servicio. El gateway no enruta esas rutas.
- Solo el gateway publica su puerto en el host.

Las pruebas que usan `internal_network` llaman a los servicios desde dentro de
la red de Docker (con `docker exec`), que es lo que podría hacer alguien que ya
tuviera acceso a esa red. Se omiten si no hay Docker en la máquina.
"""

import socket

import httpx
import pytest

# Puertos de los servicios Java que no son el gateway (8080) ni Eureka (8761).
SERVICE_PORTS = {
    "config-server": 8888,
    "auth-service": 8081,
    "cartelera-service": 8082,
    "sucursales-service": 8083,
    "confiteria-service": 8084,
    "usuarios-service": 8085,
    "facturacion-service": 8086,
    "reservas-service": 8087,
    # Redis: solo reservas habla con él.
    "redis": 6379,
    # AMQP: solo los servicios hablan con RabbitMQ. Su consola sí está en
    # 127.0.0.1:15672, como Mailpit, para las pruebas de eventos.
    "rabbitmq": 5672,
}

DIRECT_MOVIES = "http://cartelera-service:8082/api/movies"
INTERNAL_SEAT = "http://sucursales-service:8083/internal/seats/1"

# nombre -> (url, usa POST)
INTERNAL_ENDPOINTS = {
    "sucursales: butaca": (INTERNAL_SEAT, False),
    "sucursales: butacas por lote": ("http://sucursales-service:8083/internal/seats?ids=1,2", False),
    "sucursales: sala": ("http://sucursales-service:8083/internal/rooms/1", False),
    "sucursales: sede": ("http://sucursales-service:8083/internal/venues/1", False),
    "sucursales: sedes activas": ("http://sucursales-service:8083/internal/venues?status=Activo", False),
    "sucursales: salas por lote": ("http://sucursales-service:8083/internal/rooms?ids=1,2", False),
    "usuarios: validar credenciales": (
        "http://usuarios-service:8085/internal/users/validate-credentials", True),
    "cartelera: contexto de venta": (
        "http://cartelera-service:8082/internal/showtimes/{showtime}/contexto-venta", False),
    "confitería: snacks por id": ("http://confiteria-service:8084/internal/snacks?ids=1,2", False),
    "facturación: ventas de una función": (
        "http://facturacion-service:8086/internal/showtimes/{showtime}/ventas", False),
    "facturación: butacas vendidas": (
        "http://facturacion-service:8086/internal/showtimes/{showtime}/butacas-vendidas", False),
    "reservas: verificar retención": (
        "http://reservas-service:8087/internal/retenciones/verificar", True),
    "confitería: descontar stock": (
        "http://confiteria-service:8084/internal/snack-venue-stock/descontar", True),
    "confitería: reponer stock": (
        "http://confiteria-service:8084/internal/snack-venue-stock/reponer", True),
}


@pytest.fixture(scope="module")
def tokens(settings) -> dict[str, dict[str, str]]:
    assert settings.internal_token and settings.gateway_secret, (
        "Faltan INTERNAL_TOKEN o GATEWAY_SECRET en microservices/.env."
    )
    return {
        "internal": {"X-Internal-Token": settings.internal_token},
        "gateway": {"X-Gateway-Secret": settings.gateway_secret},
    }


def _internal(name: str, showtimes: list[dict]) -> tuple[str, bool]:
    url, post = INTERNAL_ENDPOINTS[name]
    return url.format(showtime=showtimes[0]["idShowtime"]), post


# ---- Desde fuera: lo que ve un navegador ----------------------------------

@pytest.mark.parametrize(
    "path",
    [
        "/internal/seats/1",
        "/internal/seats?ids=1",
        "/internal/rooms/1",
        "/internal/venues/1",
        "/internal/venues?status=Activo",
        "/internal/rooms?ids=1",
        "/internal/users/validate-credentials",
        "/internal/showtimes/x/ventas",
        "/internal/showtimes/x/butacas-vendidas",
        "/internal/retenciones/verificar",
        "/internal/showtimes/x/contexto-venta",
        "/internal/snacks?ids=1",
        "/internal/snack-venue-stock/descontar",
        "/internal/snack-venue-stock/reponer",
    ],
)
def test_el_gateway_no_enruta_internal(settings, path):
    for prefix in (settings.gateway_root, settings.base_url):
        response = httpx.get(prefix + path, timeout=30.0)
        assert response.status_code == 404 or _es_la_app_web(response), (
            f"{prefix}{path} respondió {response.status_code}")


def _es_la_app_web(response: httpx.Response) -> bool:
    """Detrás del Ingress de Kubernetes, lo que no empieza con /api lo sirve el
    frontend (index.html): la petición nunca llega al gateway."""
    return (response.status_code == 200
            and response.headers.get("content-type", "").startswith("text/html")
            and "<app-root" in response.text)


@pytest.mark.parametrize("service", list(SERVICE_PORTS))
def test_los_servicios_no_publican_su_puerto_en_el_host(settings, service):
    host = httpx.URL(settings.base_url).host
    with pytest.raises(OSError):
        socket.create_connection((host, SERVICE_PORTS[service]), timeout=3).close()


def test_un_cliente_no_puede_hacerse_pasar_por_el_gateway(api, client_headers):
    """El gateway pisa la cabecera del secreto: mandarla desde fuera no cambia nada."""
    headers = {**client_headers, "X-Gateway-Secret": "valor-inventado"}
    assert api.get("/users/profile", headers=headers).status_code == 200


# ---- Desde dentro de la red de Docker: la API pública ---------------------

def test_un_servicio_rechaza_peticiones_que_no_vienen_del_gateway(internal_network):
    assert internal_network.request(DIRECT_MOVIES).status == 403


def test_la_cabecera_fija_antigua_ya_no_abre_la_puerta(internal_network):
    response = internal_network.request(DIRECT_MOVIES, {"X-Gateway-Request": "true"})
    assert response.status == 403


def test_un_secreto_de_gateway_incorrecto_no_abre_la_puerta(internal_network):
    response = internal_network.request(DIRECT_MOVIES, {"X-Gateway-Secret": "no-es-el-secreto"})
    assert response.status == 403


def test_la_api_acepta_el_secreto_del_gateway(internal_network, tokens):
    assert internal_network.request(DIRECT_MOVIES, tokens["gateway"]).status == 200


def test_la_api_acepta_el_token_de_servicio(internal_network, tokens):
    assert internal_network.request(DIRECT_MOVIES, tokens["internal"]).status == 200


# ---- Desde dentro de la red de Docker: /internal --------------------------

@pytest.mark.parametrize("name", list(INTERNAL_ENDPOINTS))
def test_internal_exige_el_token_de_servicio(internal_network, showtimes, name):
    url, post = _internal(name, showtimes)
    assert internal_network.request(url, post=post).status == 403


@pytest.mark.parametrize("name", list(INTERNAL_ENDPOINTS))
def test_internal_rechaza_un_token_incorrecto(internal_network, showtimes, name):
    url, post = _internal(name, showtimes)
    response = internal_network.request(url, {"X-Internal-Token": "no-es-el-token"}, post=post)
    assert response.status == 403


@pytest.mark.parametrize("name", list(INTERNAL_ENDPOINTS))
def test_internal_no_acepta_el_secreto_del_gateway(internal_network, showtimes, tokens, name):
    """Aunque el gateway enrutara /internal por error, su secreto no bastaría."""
    url, post = _internal(name, showtimes)
    assert internal_network.request(url, tokens["gateway"], post=post).status == 403


def test_internal_responde_con_el_token_de_servicio(internal_network, tokens):
    response = internal_network.request(INTERNAL_SEAT, tokens["internal"])
    assert response.status == 200
    assert '"idSeat":1' in response.body


def test_las_ventas_de_una_funcion_son_una_consulta_interna(internal_network, showtimes, tokens):
    """Cartelera la usa antes de borrar una función o cambiarla de sala."""
    url, post = _internal("facturación: ventas de una función", showtimes)
    response = internal_network.request(url, tokens["internal"], post=post)
    assert response.status == 200
    assert '"entradasVendidas":' in response.body


def test_las_butacas_ya_no_se_descuentan_por_http(internal_network, showtimes, tokens):
    """Cartelera suma las butacas vendidas al recibir VentaConfirmada por RabbitMQ."""
    showtime_id = showtimes[0]["idShowtime"]
    for ruta in ("decrease-seats", "increase-seats"):
        url = f"http://cartelera-service:8082/internal/showtimes/{showtime_id}/{ruta}?cantidad=0"
        assert internal_network.request(url, tokens["internal"], post=True).status == 404


@pytest.mark.parametrize("name", ["confitería: descontar stock", "confitería: reponer stock"])
def test_el_stock_se_mueve_solo_como_operacion_interna(internal_network, showtimes, tokens, name):
    """El wget del contenedor no manda JSON: con el token, la petición pasa el
    filtro y el controlador la rechaza por el formato (400 o 415), no por
    permisos (403)."""
    url, post = _internal(name, showtimes)
    assert internal_network.request(url, tokens["internal"], post=post).status in (400, 415)


def test_ya_no_se_puede_fijar_el_stock_desde_la_red_interna(internal_network, tokens):
    """Facturación ya no pisa el stock con un valor absoluto: esa ruta desapareció."""
    url = "http://confiteria-service:8084/internal/snack-venue-stock/1"
    assert internal_network.request(url, tokens["internal"]).status in (404, 405)
