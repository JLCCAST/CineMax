"""Reportes del admin: analitica-service lee el warehouse de cinemax-analytics.

El warehouse es de otro proyecto y se llena con una carga (extracción + dbt)
desde las bases de CineMax; estas pruebas no la corren. Si el warehouse no está
levantado, como en la CI, las pruebas de datos se saltan y se comprueba el 503.
Los permisos están en test_autorizacion.py (ADMIN_READS).
"""

from __future__ import annotations

from datetime import date, datetime

import pytest


@pytest.fixture(scope="module")
def filtros(api, staff_headers):
    return api.get("/analitica/filtros", headers=staff_headers)


@pytest.fixture(scope="module")
def tablero(api, staff_headers, filtros) -> tuple[dict, dict]:
    if filtros.status_code == 503:
        pytest.skip(f"El warehouse no está disponible: {filtros.json()['message']}")
    assert filtros.status_code == 200, filtros.text
    respuesta = api.get("/analitica/tablero", headers=staff_headers)
    assert respuesta.status_code == 200, respuesta.text
    return filtros.json(), respuesta.json()


def test_sin_warehouse_responde_503_con_el_formato_comun(filtros):
    if filtros.status_code != 503:
        pytest.skip("El warehouse está levantado.")
    cuerpo = filtros.json()
    assert cuerpo["status"] == 503
    assert "warehouse" in cuerpo["message"]


def test_un_rango_al_reves_responde_400_sin_consultar_el_warehouse(api, staff_headers):
    respuesta = api.get("/analitica/tablero", headers=staff_headers,
                        params={"desde": "2026-12-20", "hasta": "2026-12-01"})
    assert respuesta.status_code == 400, respuesta.text
    assert respuesta.json()["message"] == "La fecha inicial es posterior a la final."


def test_los_filtros_traen_el_rango_las_sedes_y_la_ultima_carga(tablero):
    filtros, _ = tablero
    assert date.fromisoformat(filtros["desde"]) <= date.fromisoformat(filtros["hasta"])
    assert filtros["sedes"] == sorted(filtros["sedes"]) and filtros["sedes"]
    datetime.fromisoformat(filtros["ultimaCarga"].replace("Z", "+00:00"))


def test_sin_fechas_el_tablero_cubre_todo_el_warehouse(tablero):
    filtros, t = tablero
    assert (t["desde"], t["hasta"], t["sede"]) == (filtros["desde"], filtros["hasta"], None)
    assert t["ultimaCarga"] == filtros["ultimaCarga"]


def test_las_partes_del_tablero_cuadran_con_el_resumen(tablero):
    _, t = tablero
    r = t["resumen"]
    assert r["compras"] > 0
    assert sum(d["compras"] for d in t["ventasPorDia"]) == r["compras"]
    assert sum(d["ingresos"] for d in t["ventasPorDia"]) == pytest.approx(r["ingresos"])
    assert sum(s["cantidad"] for s in t["sedes"]) == r["compras"]
    assert sum(s["importe"] for s in t["sedes"]) == pytest.approx(r["ingresos"])
    assert sum(m["cantidad"] for m in t["metodosPago"]) == r["compras"]
    assert sum(p["importe"] for p in t["promociones"]) == pytest.approx(r["descuentos"])
    assert r["ticketPromedio"] == pytest.approx(r["ingresos"] / r["compras"], abs=0.01)
    assert sum(p["cantidad"] for p in t["peliculas"]) <= r["entradas"]
    assert 0 <= r["ocupacion"] <= 1
    assert all(0 <= f["ocupacion"] <= 1 and f["vendidas"] <= f["capacidad"] for f in t["franjas"])


def test_filtrar_por_sede_solo_cuenta_esa_sede(api, staff_headers, tablero):
    _, t = tablero
    sede = t["sedes"][0]
    respuesta = api.get("/analitica/tablero", headers=staff_headers, params={
        "desde": t["desde"], "hasta": t["hasta"], "sede": sede["nombre"]})
    assert respuesta.status_code == 200, respuesta.text
    filtrado = respuesta.json()
    assert filtrado["sede"] == sede["nombre"]
    assert filtrado["sedes"] == [sede]
    assert filtrado["resumen"]["compras"] == sede["cantidad"]
    assert filtrado["resumen"]["ingresos"] == pytest.approx(sede["importe"])


def test_un_rango_sin_ventas_da_ceros(api, staff_headers, tablero):
    respuesta = api.get("/analitica/tablero", headers=staff_headers,
                        params={"desde": "2020-01-01", "hasta": "2020-01-31"})
    assert respuesta.status_code == 200, respuesta.text
    vacio = respuesta.json()
    assert vacio["resumen"]["compras"] == 0
    assert vacio["resumen"]["ingresos"] == 0
    assert vacio["ventasPorDia"] == [] and vacio["sedes"] == [] and vacio["peliculas"] == []
