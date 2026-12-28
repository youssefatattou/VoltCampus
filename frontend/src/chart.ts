import {Component, computed, input, signal} from '@angular/core';
import {date, fmt, isSeed, Sample, time} from './models';

interface Point {x: number; y: number; sample: Sample}
const W = 720, H = 192;

// La courbe passe par les mesures, sans dépasser les extrema du segment.
function trace(points: Point[]): string {
  return points.map(({x,y},i) => {
    if (!i) return 'M' + x + ',' + y;
    const prev = points[i-1];
    const mid = (x + prev.x) / 2;
    return 'C' + mid + ',' + prev.y + ' ' + mid + ',' + y + ' ' + x + ',' + y;
  }).join(' ');
}

@Component({
  selector: 'power-chart', standalone: true,
  template: `
  @let c = chart();
  @if(c.points.length) {
    <div class="plot">
      @for(tick of c.ticks; track tick) {
        <div class="y-tick" [style.bottom.%]="tick / c.max * 100">
          <span>{{ fmt(tick/1000, c.step % 1000 === 0 ? 0 : c.step===250?2:1) }}</span>
        </div>
      }
      @for(tick of c.labels; track $index) {
        <span class="x-tick" [style.left.%]="tick.x">{{tick.text}}</span>
      }
      <svg class="series" viewBox="0 0 720 192" preserveAspectRatio="none" aria-hidden="true">
        <defs>
          <linearGradient id="fill" x1="0" x2="0" y1="0" y2="1">
            <stop offset="0" stop-color="#13b389" stop-opacity=".27"/>
            <stop offset="1" stop-color="#12b682" stop-opacity=".025"/>
          </linearGradient>
        </defs>
        @for(s of c.segments; track $index) {
          <path [attr.d]="s.area" fill="url(#fill)"/>
          <path [attr.d]="s.line" stroke="#009b73" fill="none" stroke-width="2.6"
            vector-effect="non-scaling-stroke" stroke-linecap="round" stroke-linejoin="round"/>
        }
        @if (peak()) {
          <path [attr.d]="'M0 '+ c.limit + ' H720'" stroke="#e59a32" stroke-width="1.6"
            stroke-dasharray="6 5" vector-effect="non-scaling-stroke"/>
        }
      </svg>
      @for(p of c.markers; track $index){
        <i class="point" [style.left.%]="p.x/7.2" [style.top.%]="p.y/1.92"></i>
      }
      <div class="tracker" tabindex="0" role="slider" aria-label="Relevés de puissance"
        aria-valuemin="1" [attr.aria-valuemax]="c.points.length" [attr.aria-valuenow]="index()+1"
        [attr.aria-valuetext]="summary()" (pointermove)="inspect($event)" (pointerdown)="inspect($event)"
        (pointerleave)="cursor.set(null)" (focus)="cursor.set(1)" (blur)="cursor.set(null)"
        (keydown.arrowLeft)="move(-1, $event)" (keydown.arrowRight)="move(1, $event)">
        @if (cursor() !== null) {
          @let p = c.points[index()];
          <div class="cross" [style.left.%]="p.x/7.2">
            <i class="point" [style.top.%]="p.y/1.92"></i>
            <div class="tooltip" [class.flip]="p.x>360">
              {{date(p.sample.at)}} · {{time(p.sample.at)}}<br>
              <b>{{fmt(p.sample.powerW/1000,2)}} kW</b>
              @if (isSeed(p.sample.at,seededUntil())) {<small>Historique initial</small>}
            </div>
          </div>
        }
      </div>
    </div>
  } @else {
    <div class="graph-empty">En attente des premiers relevés de la période.</div>
  }
  `
})
export class PowerChart {
  points = input.required<Sample[]>();
  hours = input.required<number>();
  peak = input<number>(0);
  end = input.required<string>();
  seededUntil = input<string|null>(null);
  cursor = signal<number|null>(null);
  fmt = fmt; date = date; time = time; isSeed = isSeed;

  chart = computed(() => {
    const samples = this.points();
    const duration = this.hours() * 3600000;
    const end = Math.max(Date.parse(this.end()),Date.parse(samples.at(-1)?.at || '1970-01-01'));
    const start = end-duration;
    const high = Math.max(1000,this.peak(),...samples.map(p=>p.powerW));
    const step = [250,500,1000,1500,2000,2500,3000,4000,5000,6000,10000].find(n=>n*5>=high*1.04) || 10000;
    const max = 5*step;
    const x = (at: string) => Math.max(0,(Date.parse(at)-start)/duration*W);
    const y = (power: number) => H*(1-power/max);
    const points = samples.map(sample=>({sample,x:x(sample.at),y:y(sample.powerW)}));
    const groups: Point[][] = [];
    const maxGap = Math.max(11*60000, duration/60);
    for (const p of points) {
      const last = groups.at(-1)?.at(-1);
      if(!last || (p.x-last.x)*duration/W>maxGap) groups.push([]);
      groups.at(-1)!.push(p);
    }
    const segments = groups.map(group => {
      const line = trace(group);
      return {line, area: line + ' V' + H + ' H' + group[0].x + 'Z'};
    });
    const markers = groups.filter((g,i)=>g.length===1 || i===groups.length-1).map(g=>g.at(-1)!);
    const ticks = Array.from({length:6}, (_,i)=>i*step);
    const labels = Array.from({length:this.hours()===168?8:7}, (_,i) => {
      const ratio = i/(this.hours()===168?7:6);
      const at = start+duration*ratio;
      return {x:ratio*100,text:this.hours()===168?date(at):time(at)};
    });
    return {points,segments,max,markers,ticks,labels,step,limit:y(this.peak())};
  });
  index = computed(() => {
    const target = (this.cursor() ?? 1)*W;
    const points = this.chart().points;
    return points.reduce((best,p,i)=>Math.abs(p.x-target)<Math.abs(points[best].x-target)?i:best,0);
  });
  summary = computed(() => {
    const p = this.chart().points[this.index()]?.sample;
    return p ? time(p.at)+' · '+fmt(p.powerW/1000,2)+' kW' : '';
  });
  inspect(e:PointerEvent){
    const rect = (e.currentTarget as HTMLElement).getBoundingClientRect();
    this.cursor.set((e.clientX-rect.left)/rect.width);
  }
  move(delta:number,e:Event){
    e.preventDefault();
    const p = this.chart().points[this.index()+delta];
    if(p) this.cursor.set(p.x/W);
  }
}
