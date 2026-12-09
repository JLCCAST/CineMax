import { Component, Input, OnDestroy, OnInit, signal } from '@angular/core';
import { Router } from '@angular/router';

export const AVISO_RETENCION_VENCIDA = 'cinemax_retencion_vencida';

// Tiempo que queda de la retención de las butacas. Si llega a cero fuera del
// mapa, el checkout vuelve a las butacas con un aviso (ya están libres).
@Component({
  selector: 'app-cuenta-regresiva',
  standalone: true,
  template: `
    <p class="cuenta" [class.urgente]="segundos() <= 60" role="timer" aria-live="off">
      <i class="fa-regular fa-clock"></i>
      Tus butacas están apartadas por <strong>{{ texto() }}</strong>
    </p>`,
  styles: [`
    .cuenta { display: flex; gap: .4rem; align-items: center; margin: 0 0 1rem; padding: .55rem .75rem;
              border-radius: 4px; background: #f3effc; color: var(--brand, #6d28d9); font-size: .85rem; }
    .cuenta.urgente { background: #fdecec; color: #b42318; }
    strong { font-variant-numeric: tabular-nums; }
  `]
})
export class CuentaRegresivaComponent implements OnInit, OnDestroy {

  @Input({ required: true }) vence!: string;
  @Input({ required: true }) idShowtime!: string;

  readonly segundos = signal(0);
  private reloj?: ReturnType<typeof setInterval>;
  private avisado = false;

  constructor(private router: Router) {}

  ngOnInit(): void {
    this.actualizar();
    this.reloj = setInterval(() => this.actualizar(), 1000);
  }

  ngOnDestroy(): void {
    if (this.reloj) clearInterval(this.reloj);
  }

  texto(): string {
    const s = this.segundos();
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  }

  private actualizar(): void {
    const quedan = Math.max(0, Math.ceil((new Date(this.vence).getTime() - Date.now()) / 1000));
    this.segundos.set(quedan);
    if (quedan === 0 && !this.avisado) {
      this.avisado = true;
      // En el mapa ya lo resuelven los avisos del WebSocket.
      if (!this.router.url.startsWith('/seats')) {
        sessionStorage.setItem(AVISO_RETENCION_VENCIDA,
          'Pasaron 5 minutos y tus butacas se liberaron. Vuelve a elegirlas.');
        this.router.navigate(['/seats'], { queryParams: { show: this.idShowtime } });
      }
    }
  }
}
