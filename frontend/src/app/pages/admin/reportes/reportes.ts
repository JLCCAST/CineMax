import { Component, ElementRef, OnDestroy, OnInit, computed, effect, inject, signal, viewChild } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import {
  BarController, BarElement, CategoryScale, Chart, ChartConfiguration, LineController, LineElement,
  LinearScale, Plugin, PointElement, Scale, Tooltip, TooltipItem
} from 'chart.js';
import { AnaliticaService, FilaReporte, FiltrosReportes, Tablero } from '../../../services/analitica.service';

Chart.register(BarController, BarElement, LineController, LineElement, PointElement, CategoryScale, LinearScale, Tooltip);

// Una sola serie por gráfico: el violeta de la marca (validado sobre fondo blanco).
const MARCA = '#6d28d9';
const TEXTO = '#1f1f23';
const TEXTO_SUAVE = '#6b6b76';
const GRILLA = '#ececf1';
const FUENTE = "12px 'Inter Variable', system-ui, sans-serif";

const SOLES = new Intl.NumberFormat('es-PE', { style: 'currency', currency: 'PEN' });
const ENTEROS = new Intl.NumberFormat('es-PE');
const PORCENTAJE = new Intl.NumberFormat('es-PE', { style: 'percent', maximumFractionDigits: 1 });

type Formato = (valor: number) => string;

// Cómo se escribe una medida: al final de la barra (completa) y en el eje (corta).
interface Medida {
  formato: Formato;
  eje: Formato;
  entera: boolean;
}

const SOLES_CORTO = new Intl.NumberFormat('es-PE', { style: 'currency', currency: 'PEN', maximumFractionDigits: 0 });
const PORCENTAJE_CORTO = new Intl.NumberFormat('es-PE', { style: 'percent', maximumFractionDigits: 0 });
const DINERO: Medida = { formato: n => SOLES.format(n), eje: n => SOLES_CORTO.format(n), entera: false };
const CONTEO: Medida = { formato: n => ENTEROS.format(n), eje: n => ENTEROS.format(n), entera: true };
const PROPORCION: Medida = { formato: n => PORCENTAJE.format(n), eje: n => PORCENTAJE_CORTO.format(n), entera: false };

// Chart.js no escribe el valor de cada barra: este plugin lo pone al final.
const valorAlFinal: Plugin<'bar'> = {
  id: 'valorAlFinal',
  afterDatasetsDraw(grafico, _args, opciones: { formato?: Formato }) {
    const formato = opciones?.formato;
    if (!formato) return;
    const { ctx } = grafico;
    const horizontal = grafico.options.indexAxis === 'y';
    const valores = grafico.data.datasets[0]?.data as number[];
    ctx.save();
    ctx.font = FUENTE;
    ctx.fillStyle = TEXTO;
    grafico.getDatasetMeta(0).data.forEach((barra, i) => {
      const { x, y } = barra.getProps(['x', 'y'], true);
      ctx.textAlign = horizontal ? 'left' : 'center';
      ctx.textBaseline = horizontal ? 'middle' : 'bottom';
      ctx.fillText(formato(valores[i]), horizontal ? x + 6 : x, horizontal ? y : y - 6);
    });
    ctx.restore();
  }
};

@Component({
  selector: 'app-admin-reportes',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './reportes.html',
  styleUrl: './reportes.css'
})
export class AdminReportes implements OnInit, OnDestroy {
  private readonly service = inject(AnaliticaService);

  readonly filtros = signal<FiltrosReportes | null>(null);
  readonly tablero = signal<Tablero | null>(null);
  readonly cargando = signal(false);
  readonly error = signal('');

  // Los edita el formulario con ngModel.
  desde = '';
  hasta = '';
  sede = '';

  readonly ultimaCarga = computed(() => {
    const carga = this.tablero()?.ultimaCarga ?? this.filtros()?.ultimaCarga;
    return carga ? new Date(carga).toLocaleString('es-PE', {
      timeZone: 'America/Lima', dateStyle: 'long', timeStyle: 'short'
    }) : '';
  });

  private readonly lienzoDias = viewChild<ElementRef<HTMLCanvasElement>>('dias');
  private readonly lienzoPeliculas = viewChild<ElementRef<HTMLCanvasElement>>('peliculas');
  private readonly lienzoSedes = viewChild<ElementRef<HTMLCanvasElement>>('sedes');
  private readonly lienzoFranjas = viewChild<ElementRef<HTMLCanvasElement>>('franjas');
  private readonly lienzoConfiteria = viewChild<ElementRef<HTMLCanvasElement>>('confiteria');
  private readonly lienzoPromociones = viewChild<ElementRef<HTMLCanvasElement>>('promociones');
  private readonly lienzoPagos = viewChild<ElementRef<HTMLCanvasElement>>('pagos');
  private graficos: Chart[] = [];

  readonly soles = (n: number) => SOLES.format(n);
  readonly enteros = (n: number) => ENTEROS.format(n);
  readonly porcentaje = (n: number) => PORCENTAJE.format(n);

  constructor() {
    // Se vuelve a dibujar cuando llegan datos nuevos o aparecen los lienzos.
    effect(() => {
      const tablero = this.tablero();
      const lienzos = {
        dias: this.lienzoDias(), peliculas: this.lienzoPeliculas(), sedes: this.lienzoSedes(),
        franjas: this.lienzoFranjas(), confiteria: this.lienzoConfiteria(),
        promociones: this.lienzoPromociones(), pagos: this.lienzoPagos()
      };
      this.dibujar(tablero, lienzos);
    });
  }

  ngOnInit(): void {
    this.service.filtros().subscribe({
      next: filtros => {
        this.filtros.set(filtros);
        const hoy = new Date().toLocaleDateString('en-CA', { timeZone: 'America/Lima' });
        this.desde = filtros.desde ?? hoy;
        this.hasta = filtros.hasta ?? hoy;
        this.cargar();
      },
      error: e => this.error.set(this.mensaje(e))
    });
  }

  ngOnDestroy(): void {
    this.graficos.forEach(g => g.destroy());
  }

  cargar(): void {
    if (this.desde && this.hasta && this.desde > this.hasta) {
      this.error.set('La fecha inicial es posterior a la final.');
      return;
    }
    this.cargando.set(true);
    this.error.set('');
    this.service.tablero(this.desde, this.hasta, this.sede).subscribe({
      next: tablero => {
        this.tablero.set(tablero);
        this.cargando.set(false);
      },
      error: e => {
        this.error.set(this.mensaje(e));
        this.cargando.set(false);
      }
    });
  }

  // Barras horizontales: el alto crece con la cantidad de filas.
  alto(filas: number): number {
    return Math.max(140, 48 + filas * 34);
  }

  fecha(iso: string): string {
    return new Date(`${iso}T00:00:00`).toLocaleDateString('es-PE', { day: 'numeric', month: 'short' });
  }

  private mensaje(e: HttpErrorResponse): string {
    const texto = e.error?.message || 'No se pudieron cargar los reportes.';
    return e.status === 503
      ? `${texto} Los reportes salen del warehouse de CineMax Analytics: tiene que estar levantado y con una carga hecha.`
      : texto;
  }

  private dibujar(tablero: Tablero | null, lienzos: Record<string, ElementRef<HTMLCanvasElement> | undefined>): void {
    this.graficos.forEach(g => g.destroy());
    this.graficos = [];
    if (!tablero) return;

    const crear = (lienzo: ElementRef<HTMLCanvasElement> | undefined, config: ChartConfiguration) => {
      if (lienzo) this.graficos.push(new Chart(lienzo.nativeElement, config));
    };
    crear(lienzos['dias'], this.linea(
      tablero.ventasPorDia.map(d => this.fecha(d.fecha)), tablero.ventasPorDia.map(d => d.ingresos)));
    crear(lienzos['peliculas'], this.barras(tablero.peliculas, f => f.cantidad, CONTEO,
      f => `${this.enteros(f.cantidad)} entradas · ${this.soles(f.importe)}`));
    crear(lienzos['sedes'], this.barras(tablero.sedes, f => f.importe, DINERO,
      f => `${this.soles(f.importe)} · ${this.enteros(f.cantidad)} compras`));
    crear(lienzos['franjas'], this.columnasDeOcupacion(tablero));
    crear(lienzos['confiteria'], this.barras(tablero.confiteria, f => f.cantidad, CONTEO,
      f => `${this.enteros(f.cantidad)} unidades · ${this.soles(f.importe)}`));
    crear(lienzos['promociones'], this.barras(tablero.promociones, f => f.cantidad, CONTEO,
      f => `${this.enteros(f.cantidad)} compras · ${this.soles(f.importe)} de descuento`));
    crear(lienzos['pagos'], this.barras(tablero.metodosPago, f => f.cantidad, CONTEO,
      f => `${this.enteros(f.cantidad)} compras · ${this.soles(f.importe)}`));
  }

  // Eje de valores: pocas marcas, sin rotar y con un formato corto (S/ 200, 40 %).
  private ejeDeValores(medida: Medida, extra: Record<string, unknown> = {}) {
    return {
      beginAtZero: true,
      grace: '12%',
      grid: { color: GRILLA },
      border: { display: false },
      ticks: {
        color: TEXTO_SUAVE, font: { size: 12 }, maxRotation: 0, maxTicksLimit: 5,
        ...(medida.entera ? { precision: 0 } : {}),
        callback: (v: string | number) => medida.eje(Number(v))
      },
      ...extra
    };
  }

  // Eje de nombres: los largos se acortan (el nombre completo sale en el tooltip y en la tabla).
  private ejeDeNombres(partir: boolean) {
    return {
      grid: { display: false },
      border: { display: false },
      ticks: {
        color: TEXTO, font: { size: 12 }, autoSkip: false, maxRotation: 0,
        callback(this: Scale, v: string | number) {
          // Dentro del admin de CineMax, el prefijo de las sedes no aporta.
          const nombre = this.getLabelForValue(Number(v)).replace(/^CineMax /, '');
          if (partir) return nombre.replace(' (', '\n(').split('\n');
          return nombre.length > 18 ? `${nombre.slice(0, 17)}…` : nombre;
        }
      }
    };
  }

  private barras(filas: FilaReporte[], valor: (f: FilaReporte) => number, medida: Medida,
                 detalle: (f: FilaReporte) => string): ChartConfiguration {
    return {
      type: 'bar',
      data: {
        labels: filas.map(f => f.nombre),
        datasets: [{
          data: filas.map(valor), backgroundColor: MARCA, borderRadius: 4, borderSkipped: 'start',
          maxBarThickness: 24, categoryPercentage: 0.7
        }]
      },
      options: {
        indexAxis: 'y',
        responsive: true,
        maintainAspectRatio: false,
        layout: { padding: { right: 84 } },
        scales: { x: this.ejeDeValores(medida), y: this.ejeDeNombres(false) },
        plugins: {
          tooltip: { callbacks: { label: (ctx: TooltipItem<'bar'>) => detalle(filas[ctx.dataIndex]) } },
          valorAlFinal: { formato: medida.formato }
        } as any
      },
      plugins: [valorAlFinal as Plugin]
    };
  }

  private columnasDeOcupacion(tablero: Tablero): ChartConfiguration {
    return {
      type: 'bar',
      data: {
        labels: tablero.franjas.map(f => f.franja),
        datasets: [{
          data: tablero.franjas.map(f => f.ocupacion), backgroundColor: MARCA, borderRadius: 4,
          borderSkipped: 'start', maxBarThickness: 24
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        layout: { padding: { top: 18 } },
        scales: { x: this.ejeDeNombres(true), y: this.ejeDeValores(PROPORCION, { max: 1, grace: 0 }) },
        plugins: {
          tooltip: {
            callbacks: {
              label: (ctx: TooltipItem<'bar'>) => {
                const f = tablero.franjas[ctx.dataIndex];
                return `${this.porcentaje(f.ocupacion)} · ${this.enteros(f.vendidas)} de ${this.enteros(f.capacidad)} butacas en ${this.enteros(f.funciones)} funciones`;
              }
            }
          },
          valorAlFinal: { formato: PROPORCION.formato }
        } as any
      },
      plugins: [valorAlFinal as Plugin]
    };
  }

  private linea(etiquetas: string[], valores: number[]): ChartConfiguration {
    return {
      type: 'line',
      data: {
        labels: etiquetas,
        datasets: [{
          data: valores, borderColor: MARCA, backgroundColor: MARCA, borderWidth: 2,
          pointRadius: 4, pointHoverRadius: 6, tension: 0.2
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        interaction: { mode: 'index', intersect: false },
        scales: { x: this.ejeDeNombres(false), y: this.ejeDeValores(DINERO) },
        plugins: { tooltip: { callbacks: { label: ctx => DINERO.formato(Number(ctx.parsed.y)) } } }
      }
    };
  }
}
