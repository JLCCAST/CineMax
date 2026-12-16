import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../environments/environment';

export type EstadoButaca = 'LIBRE' | 'RETENIDA' | 'VENDIDA';

export interface ButacaDelMapa {
  idSeat: number;
  rowLetter: string;
  columnNumber: number;
  status: string;
  nameSeatType: string;
  estado: EstadoButaca;
  mia: boolean;
}

export interface MapaDeButacas {
  idShowtime: string;
  butacas: ButacaDelMapa[];
  misRetencionesVencen: string | null;
}

export interface Retencion {
  idShowtime: string;
  idSeats: number[];
  vence: string;
}

// Aviso del WebSocket: varias butacas de una función cambiaron de estado.
export interface AvisoDeButacas {
  tipo: 'butacas' | 'conectado';
  idShowtime: string;
  idSeats?: number[];
  estado?: EstadoButaca;
}

// reservas-service: el estado de cada butaca (libre, retenida o vendida) y el
// mapa en vivo. Una butaca se retiene 5 minutos para quien la elige.
@Injectable({ providedIn: 'root' })
export class ReservasService {

  private readonly base = `${environment.apiUrl}/reservas/funciones`;

  constructor(private http: HttpClient) {}

  mapa(idShowtime: string): Observable<MapaDeButacas> {
    return this.http.get<MapaDeButacas>(`${this.base}/${idShowtime}/butacas`);
  }

  retener(idShowtime: string, idSeats: number[]): Observable<Retencion> {
    return this.http.post<Retencion>(`${this.base}/${idShowtime}/retenciones`, { idSeats });
  }

  liberar(idShowtime: string, idSeat: number): Observable<unknown> {
    return this.http.delete(`${this.base}/${idShowtime}/retenciones/${idSeat}`);
  }

  liberarTodas(idShowtime: string): Observable<unknown> {
    return this.http.delete(`${this.base}/${idShowtime}/retenciones`);
  }

  // Avisos en vivo de una función. Si la conexión se corta, se reabre sola a los
  // 3 s; el aviso "conectado" de cada apertura sirve para recargar el mapa.
  enVivo(idShowtime: string): Observable<AvisoDeButacas> {
    // apiUrl puede ser relativa (/api/v1): se completa con la dirección de la página,
    // y http pasa a ws (https a wss).
    const api = new URL(environment.apiUrl, window.location.href).href.replace(/^http/, 'ws');
    const url = `${api}/reservas/ws?funcion=${encodeURIComponent(idShowtime)}`;
    return new Observable<AvisoDeButacas>(observador => {
      let socket: WebSocket | null = null;
      let reintento: ReturnType<typeof setTimeout> | null = null;
      let cerrado = false;

      const abrir = () => {
        socket = new WebSocket(url);
        socket.onmessage = evento => {
          try { observador.next(JSON.parse(evento.data)); } catch { /* mensaje ilegible: se ignora */ }
        };
        socket.onclose = () => {
          if (!cerrado) reintento = setTimeout(abrir, 3000);
        };
      };
      abrir();

      return () => {
        cerrado = true;
        if (reintento) clearTimeout(reintento);
        socket?.close();
      };
    });
  }
}
