import { Component, OnInit, OnDestroy, ChangeDetectorRef } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Router, ActivatedRoute, RouterModule } from '@angular/router';
import { Subscription } from 'rxjs';
import { BookingService } from '../../../services/booking';
import { AuthService } from '../../../services/auth.service';
import { ShowtimeService } from '../../../services/showtime.service';
import { AvisoDeButacas, ButacaDelMapa, ReservasService } from '../../../services/reservas.service';

import { Offcanvas } from 'bootstrap';
import { BookingSummaryComponent } from '../shared/booking-summary/booking-summary';
import { CheckoutStepperComponent } from '../shared/checkout-stepper/checkout-stepper';
import { AVISO_RETENCION_VENCIDA } from '../shared/cuenta-regresiva/cuenta-regresiva';

type EstadoBase = 'disponible' | 'wheelchair';

interface SeatCell {
  idSeat: number;
  codigo: string;
  fila: string;
  columna: number;
  // retenida: la está eligiendo otra persona. Las propias van en "seleccionados".
  estado: EstadoBase | 'ocupado' | 'mantenimiento' | 'retenida';
  base: EstadoBase;
  esOculto: boolean;
}

// Mapa de butacas en vivo. Cada butaca que se elige queda retenida 5 minutos en
// reservas-service; quien mira la misma sala la ve ocupada al instante por WebSocket.
@Component({
  selector: 'app-seats',
  standalone: true,
  imports: [CommonModule, RouterModule, BookingSummaryComponent, CheckoutStepperComponent],
  templateUrl: './seats.html',
  styleUrl: './seats.css'
})
export class Seats implements OnInit, OnDestroy {

  idShowtime: string | null = null;
  resumen: any = null;

  filas: string[] = [];
  columnas: number[] = [];
  matrizAsientos: Map<string, SeatCell> = new Map();
  private porId: Map<number, SeatCell> = new Map();

  seleccionados: SeatCell[] = [];
  readonly MAX_ASIENTOS = 10;

  cargando = true;
  error = '';
  aviso = '';
  // Butacas con una petición en curso: no se pueden volver a tocar hasta que responda.
  private enCurso = new Set<number>();
  private enVivo?: Subscription;

  constructor(
    private router: Router,
    private route: ActivatedRoute,
    private bookingService: BookingService,
    private authService: AuthService,
    private reservasService: ReservasService,
    private showtimeService: ShowtimeService,
    private cdr: ChangeDetectorRef
  ) {}

  ngOnInit(): void {
    const paramId = this.route.snapshot.queryParamMap.get('show')
      ?? this.route.snapshot.queryParamMap.get('idShowtime');
    if (paramId) {
      this.idShowtime = paramId;
      this.bookingService.iniciarReserva(this.idShowtime);
    } else if (this.bookingService.idShowtime) {
      this.idShowtime = this.bookingService.idShowtime;
    } else {
      this.error = 'No se especificó una función. Vuelve a la cartelera.';
      this.cargando = false;
      return;
    }

    // Si la retención venció en otro paso, el checkout vuelve aquí con este aviso.
    const vencida = sessionStorage.getItem(AVISO_RETENCION_VENCIDA);
    if (vencida) {
      this.aviso = vencida;
      sessionStorage.removeItem(AVISO_RETENCION_VENCIDA);
    }

    this.resumen = this.bookingService.obtenerResumen();
    this.cargarDatos();
    this.escucharCambios();
  }

  ngOnDestroy(): void {
    this.enVivo?.unsubscribe();
  }

  cargarDatos(): void {
    this.cargando = true;

    this.showtimeService.getShowtimeSummary(this.idShowtime!).subscribe({
      next: (data) => {
        const fechaHora = `${data.showDate} ${data.startTime}`;
        this.bookingService.guardarInfoShowtime({
          nombre: data.titleMovie,
          formato: data.languageFormat,
          poster: data.posterUrl,
          cine: data.nameVenue,
          sala: data.nameRoom,
          idVenue: data.idVenue,
          fechaHora
        });
        this.resumen = this.bookingService.obtenerResumen();
        this.cdr.detectChanges();
      },
      error: () => this.error = 'No se pudo cargar la información de la función.'
    });

    this.cargarMapa();
  }

  // El mapa trae, con sesión, cuáles butacas son mías: así se recupera la
  // elección al volver de otro paso o al recargar la página.
  private cargarMapa(): void {
    this.reservasService.mapa(this.idShowtime!).subscribe({
      next: (mapa) => {
        this.construirMatriz(mapa.butacas);
        this.seleccionados = mapa.butacas
          .filter(b => b.mia)
          .map(b => this.porId.get(b.idSeat))
          .filter((c): c is SeatCell => !!c);
        this.bookingService.guardarVencimiento(this.seleccionados.length ? mapa.misRetencionesVencen : null);
        this.resumen = this.bookingService.obtenerResumen();
        this.cargando = false;
        this.cdr.detectChanges();
      },
      error: () => {
        this.error = 'No se pudieron cargar los asientos.';
        this.cargando = false;
        this.cdr.detectChanges();
      }
    });
  }

  private escucharCambios(): void {
    this.enVivo = this.reservasService.enVivo(this.idShowtime!).subscribe(aviso => {
      if (aviso.tipo === 'conectado') {
        // Al reconectar se pudo perder algún aviso: el mapa se vuelve a pedir.
        if (!this.cargando) this.cargarMapa();
        return;
      }
      this.aplicarAviso(aviso);
      this.cdr.detectChanges();
    });
  }

  private aplicarAviso(aviso: AvisoDeButacas): void {
    let perdidas = 0;
    for (const id of aviso.idSeats ?? []) {
      const cell = this.porId.get(id);
      if (!cell || this.enCurso.has(id)) continue;
      const mia = this.seleccionados.some(s => s.idSeat === id);
      if (aviso.estado === 'VENDIDA') {
        cell.estado = 'ocupado';
      } else if (aviso.estado === 'RETENIDA') {
        if (!mia) cell.estado = 'retenida';
      } else if (aviso.estado === 'LIBRE') {
        cell.estado = cell.base;
        if (mia) perdidas++;  // venció mientras la tenía elegida
      }
      if (mia && aviso.estado !== 'RETENIDA') {
        this.seleccionados = this.seleccionados.filter(s => s.idSeat !== id);
      }
    }
    if (perdidas) {
      this.aviso = 'Pasaron 5 minutos y tus butacas se liberaron. Vuelve a elegirlas.';
      if (!this.seleccionados.length) this.bookingService.guardarVencimiento(null);
      this.resumen = this.bookingService.obtenerResumen();
    }
  }

  construirMatriz(asientos: ButacaDelMapa[]): void {
    this.matrizAsientos.clear();
    this.porId.clear();

    const filasSet = new Set<string>();
    const colsSet  = new Set<number>();
    asientos.forEach(a => {
      filasSet.add(a.rowLetter);
      colsSet.add(a.columnNumber);
    });
    this.filas    = Array.from(filasSet).sort();
    this.columnas = Array.from(colsSet).sort((a, b) => a - b);

    asientos.forEach(a => {
      const codigo = `${a.rowLetter}${a.columnNumber}`;
      const base: EstadoBase = a.nameSeatType === 'WHEELCHAIR' ? 'wheelchair' : 'disponible';
      let estado: SeatCell['estado'] = base;
      if (a.status === 'MANTENIMIENTO') {
        estado = 'mantenimiento';
      } else if (a.estado === 'VENDIDA') {
        estado = 'ocupado';
      } else if (a.estado === 'RETENIDA' && !a.mia) {
        estado = 'retenida';
      }
      const cell: SeatCell = {
        idSeat: a.idSeat, codigo, fila: a.rowLetter, columna: a.columnNumber,
        estado, base, esOculto: a.status === 'OCULTO'
      };
      this.matrizAsientos.set(codigo, cell);
      this.porId.set(a.idSeat, cell);
    });
  }

  getAsiento(fila: string, col: number): SeatCell | undefined {
    return this.matrizAsientos.get(`${fila}${col}`);
  }

  getEstadoVisible(cell: SeatCell): string {
    if (this.estaSeleccionado(cell)) return 'seleccionado';
    return cell.estado;
  }

  bloqueada(cell: SeatCell): boolean {
    if (this.estaSeleccionado(cell)) return false;
    return cell.estado === 'ocupado' || cell.estado === 'mantenimiento' || cell.estado === 'retenida';
  }

  toggleAsiento(cell: SeatCell): void {
    if (cell.esOculto || this.enCurso.has(cell.idSeat)) return;
    if (!this.estaSeleccionado(cell) && this.bloqueada(cell)) return;

    // Retener exige sesión: sin ella, se abre el panel de acceso.
    if (!this.authService.isLoggedIn()) {
      this.abrirAcceso();
      return;
    }
    this.aviso = '';
    if (this.estaSeleccionado(cell)) {
      this.soltar(cell);
    } else {
      this.retener(cell);
    }
  }

  private retener(cell: SeatCell): void {
    if (this.seleccionados.length >= this.MAX_ASIENTOS) {
      this.aviso = `Puedes elegir como máximo ${this.MAX_ASIENTOS} butacas por compra.`;
      return;
    }
    this.enCurso.add(cell.idSeat);
    this.reservasService.retener(this.idShowtime!, [cell.idSeat]).subscribe({
      next: (retencion) => {
        this.enCurso.delete(cell.idSeat);
        this.seleccionados = [...this.seleccionados, cell];
        // La cuenta regresiva sigue a la retención que vence primero.
        const actual = this.bookingService.obtenerResumen().retencionVence;
        if (!actual || new Date(retencion.vence) < new Date(actual) || this.seleccionados.length === 1) {
          this.bookingService.guardarVencimiento(retencion.vence);
        }
        this.resumen = this.bookingService.obtenerResumen();
        this.cdr.detectChanges();
      },
      error: (err) => {
        this.enCurso.delete(cell.idSeat);
        if (err.status === 401) {
          this.abrirAcceso();
        } else {
          this.aviso = err.error?.message ?? 'No se pudo retener la butaca. Intenta de nuevo.';
          if (err.status === 409 && /vendida/i.test(this.aviso)) cell.estado = 'ocupado';
          else if (err.status === 409 && /otra persona/i.test(this.aviso)) cell.estado = 'retenida';
        }
        this.cdr.detectChanges();
      }
    });
  }

  private soltar(cell: SeatCell): void {
    this.enCurso.add(cell.idSeat);
    this.seleccionados = this.seleccionados.filter(s => s.idSeat !== cell.idSeat);
    cell.estado = cell.base;
    if (!this.seleccionados.length) this.bookingService.guardarVencimiento(null);
    this.resumen = this.bookingService.obtenerResumen();
    this.reservasService.liberar(this.idShowtime!, cell.idSeat).subscribe({
      next: () => { this.enCurso.delete(cell.idSeat); this.cdr.detectChanges(); },
      error: () => { this.enCurso.delete(cell.idSeat); this.cargarMapa(); }
    });
  }

  private abrirAcceso(): void {
    const offcanvasEl = document.getElementById('authOffcanvas');
    if (offcanvasEl) {
      Offcanvas.getOrCreateInstance(offcanvasEl).show();
    }
  }

  estaSeleccionado(cell: SeatCell): boolean {
    return this.seleccionados.some(s => s.idSeat === cell.idSeat);
  }

  // El resumen muestra las butacas elegidas antes de guardarlas en la reserva.
  get resumenEnVivo(): any {
    return this.resumen ? { ...this.resumen, asientos: this.seleccionados.map(s => s.codigo) } : null;
  }

  get codigosSeleccionados(): string {
    if (!this.seleccionados.length) return 'Ninguno';
    return this.seleccionados.map(s => s.codigo).join(', ');
  }

  irSiguientePaso(): void {
    if (!this.seleccionados.length) {
      this.aviso = 'Elige al menos una butaca.';
      return;
    }
    if (!this.authService.isLoggedIn()) {
      this.abrirAcceso();
      return;
    }
    const codigos = this.seleccionados.map(s => s.codigo);
    const ids     = this.seleccionados.map(s => s.idSeat);
    const vence   = this.bookingService.obtenerResumen().retencionVence ?? null;

    this.bookingService.guardarAsientosYLimpiarSiguientes(codigos, ids);
    this.bookingService.guardarVencimiento(vence);
    this.router.navigate(['/tickets']);
  }

  // Cancelar suelta las butacas retenidas para que otros puedan elegirlas.
  cancelar(): void {
    if (this.idShowtime && this.seleccionados.length && this.authService.isLoggedIn()) {
      this.reservasService.liberarTodas(this.idShowtime).subscribe({ error: () => {} });
    }
    this.bookingService.limpiar();
    this.router.navigate(['/movies']);
  }
}
