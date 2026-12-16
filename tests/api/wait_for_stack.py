"""Espera a que el stack esté listo para las pruebas.

Uso:
    python tests/api/wait_for_stack.py [--timeout SEGUNDOS]

"Listo" significa que cada servicio responde a través del gateway y que las
llamadas entre servicios funcionan. No basta con mirar el estado de los
contenedores: un servicio recién registrado en Eureka tarda hasta 30 segundos
en ser visible para los demás.

Además, las fallas del arranque quedan en la ventana de los circuitos de
facturación: con 3 fallas, la 2.ª llamada buena después todavía abre el circuito
(3 de 5). Por eso se exigen varias rondas seguidas sin fallas.

Termina con código 0 si el stack está listo y con 1 si se agota el tiempo.
"""

from __future__ import annotations

import argparse
import sys
import time

import httpx

from support import ConfigError, bearer, load_settings

# (servicio, ruta pública que debe responder 200)
PUBLIC_CHECKS = [
    ("cartelera-service", "/movies"),
    ("sucursales-service", "/venues/public"),
    ("confiteria-service", "/snack-categories"),
    ("usuarios-service", "/documents"),
]


def pending_services(api: httpx.Client, admin_email: str, admin_password: str) -> list[str]:
    """Devuelve lo que todavía no responde, con el motivo."""
    pending: list[str] = []

    def check(name: str, call) -> httpx.Response | None:
        try:
            response = call()
        except httpx.TransportError as error:
            pending.append(f"{name} ({type(error).__name__})")
            return None
        if response.status_code != 200:
            pending.append(f"{name} (HTTP {response.status_code})")
            return None
        return response

    for name, path in PUBLIC_CHECKS:
        check(name, lambda path=path: api.get(path))

    # Cartelera pide a sucursales el nombre de sala y sede de cada función. Si
    # todavía no la ve en Eureka, la lista sale sin esos nombres.
    listed = check("cartelera-service", lambda: api.get("/showtimes"))
    if listed is not None:
        showtimes = listed.json()
        if any(not s.get("nameVenue") for s in showtimes):
            pending.append("cartelera-service (aún no ve a sucursales-service)")
        elif showtimes:
            # El mapa de butacas recorre facturación -> cartelera y sucursales.
            first = showtimes[0]["idShowtime"]
            check("facturacion-service", lambda: api.get(f"/availability/showtimes/{first}/seats"))
            # El mapa en vivo recorre reservas -> cartelera, sucursales, facturación y Redis.
            check("reservas-service", lambda: api.get(f"/reservas/funciones/{first}/butacas"))

    # El login recorre gateway -> auth-service -> usuarios-service -> PostgreSQL.
    logged_in = check(
        "auth-service",
        lambda: api.post("/auth/login", json={"email": admin_email, "password": admin_password}),
    )
    if logged_in is not None:
        # "Mis compras" recorre gateway -> facturacion-service -> usuarios-service.
        headers = bearer(logged_in.json()["token"])
        check(
            "facturacion-service",
            lambda: api.get("/sale-transactions/my-purchases", headers=headers),
        )
        # El admin no tiene VIEW_DASHBOARD: un 403 dice que analitica-service está
        # registrado (un 503 sería el gateway sin instancias o el warehouse apagado).
        try:
            reportes = api.get("/analitica/filtros", headers=headers).status_code
        except httpx.TransportError as error:
            reportes = type(error).__name__
        if reportes != 403:
            pending.append(f"analitica-service ({reportes})")
    else:
        pending.append("facturacion-service (depende del login)")
    return pending


# Servicios que no tienen ruta en el gateway y solo escuchan eventos. Su cola
# existe desde que arrancan: una venta anterior no les llega.
COLAS_CON_CONSUMIDOR = [("notificaciones-service", "notificaciones.ventas-confirmadas")]


def colas_sin_consumidor(settings) -> list[str]:
    if not settings.rabbitmq_user or not settings.rabbitmq_password:
        return []
    pending: list[str] = []
    auth = (settings.rabbitmq_user, settings.rabbitmq_password)
    with httpx.Client(base_url=settings.rabbitmq_api, auth=auth, timeout=5.0) as rabbit:
        for name, cola in COLAS_CON_CONSUMIDOR:
            try:
                response = rabbit.get(f"/queues/%2F/{cola}")
            except httpx.TransportError as error:
                pending.append(f"{name} (RabbitMQ: {type(error).__name__})")
                continue
            if response.status_code != 200:
                pending.append(f"{name} (cola {cola}: HTTP {response.status_code})")
            elif response.json().get("consumers", 0) < 1:
                pending.append(f"{name} (cola {cola} sin consumidor)")
    return pending


# Rondas seguidas sin fallas que se exigen antes de dar el stack por listo.
RONDAS_ESTABLES = 4


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--timeout", type=int, default=600, help="segundos máximos de espera")
    parser.add_argument("--interval", type=int, default=5, help="segundos entre intentos")
    args = parser.parse_args()

    try:
        settings = load_settings()
    except ConfigError as error:
        print(error, file=sys.stderr)
        return 1

    deadline = time.monotonic() + args.timeout
    last_report = report = ""
    estables = 0
    with httpx.Client(base_url=settings.base_url, timeout=10.0) as api:
        while True:
            pending = pending_services(api, settings.admin_email, settings.admin_password)
            pending += colas_sin_consumidor(settings)
            if not pending:
                estables += 1
                if estables >= RONDAS_ESTABLES:
                    print(f"Stack listo en {settings.base_url}")
                    return 0
                print(f"Todo responde; confirmando ({estables}/{RONDAS_ESTABLES})", flush=True)
                last_report = ""
                report = "las llamadas entre servicios todavía no son estables"
            else:
                estables = 0
                report = ", ".join(pending)
                if report != last_report:
                    print(f"Esperando: {report}", flush=True)
                    last_report = report
            if time.monotonic() >= deadline:
                print(
                    f"Tiempo agotado tras {args.timeout} s. Sigue sin responder: {report}\n"
                    "Revisa `docker compose ps` y `docker compose logs <servicio>`. Si el "
                    "administrador semilla cambió, define TEST_ADMIN_EMAIL y TEST_ADMIN_PASSWORD.",
                    file=sys.stderr,
                )
                return 1
            time.sleep(args.interval)


if __name__ == "__main__":
    sys.exit(main())
