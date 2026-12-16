import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../environments/environment';

export interface FiltrosReportes {
  desde: string | null;
  hasta: string | null;
  sedes: string[];
  ultimaCarga: string | null;
}

export interface FilaReporte {
  nombre: string;
  cantidad: number;
  importe: number;
}

export interface FranjaReporte {
  franja: string;
  funciones: number;
  vendidas: number;
  capacidad: number;
  ocupacion: number;
}

export interface Tablero {
  desde: string;
  hasta: string;
  sede: string | null;
  ultimaCarga: string | null;
  resumen: {
    compras: number;
    ingresos: number;
    ticketPromedio: number;
    entradas: number;
    descuentos: number;
    ingresoConfiteria: number;
    ocupacion: number;
  };
  ventasPorDia: { fecha: string; compras: number; ingresos: number }[];
  peliculas: FilaReporte[];
  sedes: FilaReporte[];
  franjas: FranjaReporte[];
  confiteria: FilaReporte[];
  promociones: FilaReporte[];
  metodosPago: FilaReporte[];
}

// Reportes de analitica-service, que lee el warehouse de cinemax-analytics.
@Injectable({ providedIn: 'root' })
export class AnaliticaService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiUrl}/analitica`;

  filtros(): Observable<FiltrosReportes> {
    return this.http.get<FiltrosReportes>(`${this.base}/filtros`);
  }

  tablero(desde: string, hasta: string, sede: string): Observable<Tablero> {
    let params = new HttpParams().set('desde', desde).set('hasta', hasta);
    if (sede) params = params.set('sede', sede);
    return this.http.get<Tablero>(`${this.base}/tablero`, { params });
  }
}
