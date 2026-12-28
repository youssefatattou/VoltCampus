import {Component, computed, HostListener, importProvidersFrom, OnDestroy, provideZonelessChangeDetection, signal, viewChild, ElementRef} from '@angular/core';
import {bootstrapApplication} from '@angular/platform-browser';
import {Activity, ArrowDownToLine, ArrowRight, Building2, CalendarDays, ChartNoAxesCombined, Check, ChevronDown, ChevronLeft, ChevronRight, CircleAlert, Clock3, DoorOpen, Gauge, History, Info, LayoutDashboard, Lightbulb, LucideAngularModule, RefreshCw, Search, Settings2, Snowflake, Sun, Thermometer, Users, X, Zap} from 'lucide-angular';
import {Dashboard, date, fmt, isSeed, Mode, num, Page, Room, Sample, Settings, time} from './models';
import {PowerChart} from './chart';

const tabs = [
  {id:'accueil',icon:'layout-dashboard',name:'Vue d’ensemble',heading:'Tableau de bord'},
  {id:'salles',icon:'door-open',name:'Salles',heading:'Gestion des salles'},
  {id:'historique',icon:'history',name:'Historique',heading:'Historique des mesures'},
  {id:'reglages',icon:'settings-2',name:'Paramètres',heading:'Paramètres d’automatisation'}
] as const;
const limits = [
  {key:'vacancySeconds', label:'Délai après départ', icon:'clock-3', text:'Temps d’attente avant de couper les deux équipements d’une salle vide.', unit:'s', min:0, max:3600},
  {key:'temperatureC', label:'Seuil de climatisation', icon:'snowflake', text:'En salle occupée, la climatisation démarre dès cette température.', unit:'°C', min:18, max:30},
  {key:'minLux', label:'Seuil d’éclairage', icon:'sun', text:'La lumière s’allume si l’éclairement naturel passe sous ce seuil en présence d’occupants.', unit:'lux', min:50, max:1000},
  {key:'peakW', label:'Seuil de puissance', icon:'gauge', text:'Si la prévision dépasse ce seuil, le système peut différer la climatisation des salles encore fraîches.', unit:'W', min:1000, max:20000}
] as const;

async function api<T>(endpoint: string, body?: object):Promise<T>{
  const response = await fetch('/api/'+endpoint, {
    signal: AbortSignal.timeout(16000), cache:'no-store',
    ...(body ? { method:'PUT', headers:{'Content-Type':'application/json'}, body:JSON.stringify(body) } : {})
  });
  if(!response.ok) throw new Error(String(response.status));
  return body ? undefined as T : response.json();
}

@Component({
  selector:'app-root', standalone:true, imports:[LucideAngularModule,PowerChart],
  templateUrl:'./app.html'
})
class App implements OnDestroy {
  tabs=tabs; limits=limits; num=num; fmt=fmt; time=time; date=date; isSeed=isSeed;
  page = signal<Page>('accueil');
  title = computed(()=>tabs.find(t=>t.id===this.page())!.heading);
  dashboard = signal<Dashboard|null>(null);
  history = signal<Sample[]>([]);
  loading = signal(true);
  disconnected = signal(false);
  historyError = signal(false);
  period = signal(24);
  filter = signal('all');
  roomId = signal(0);
  search = signal('');
  offset = signal(0);
  settings = signal<Settings|null>(null);
  selection = signal(0);
  panel = viewChild<ElementRef<HTMLDialogElement>>('panel');
  saving = signal(false);
  feedback = signal('');
  error = signal('');
  refreshing=signal(false);
  all = computed(() => [...this.dashboard()?.rooms ?? []].sort((a,b)=>a.id-b.id));
  online = computed(() => this.all().filter(r=>r.online));
  occupied = computed(() => this.online().filter(r=>r.occupied).length);
  power = computed(() => this.online().reduce((a,r)=>a+r.powerW,0));
  temperature = computed(() => this.online().reduce((a,r)=>a+r.temperature,0) / this.online().length);
  selected = computed(() => this.all().find(r=>r.id===this.selection()));
  deferrals = computed(() => this.online().filter(r=>r.deferred).length);
  filtered = computed(() => this.all().filter(r =>
    ('salle '+num(r.id)).includes(this.search().trim().toLowerCase()) &&
    (this.filter()==='all' || (this.filter()==='occupied' && r.online && r.occupied) ||
    (this.filter()==='free' && r.online && !r.occupied) || (this.filter()==='manual' && r.mode==='MANUAL')
    || (this.filter()==='offline' && !r.online))));
  recent = computed(() => [...this.history()].reverse().slice(this.offset(),this.offset()+12));
  day = computed(()=> new Date(this.dashboard()?.at || Date.now()).toLocaleDateString('fr-FR',{
    weekday:'long',day:'numeric',month:'long',year:'numeric'
  }));
  seeded = computed(()=>this.history().some(p=>isSeed(p.at,this.dashboard()?.seededUntil??null)));
  private serial = 0;
  private auto = window.setInterval(()=>{ if(!document.hidden && !this.saving() && !this.busy) this.reload(); },5000);
  private busy = false;
  private feedbackTimer = 0;

  constructor(){this.navigate();}
  ngOnDestroy(){clearInterval(this.auto); clearTimeout(this.feedbackTimer);}

  @HostListener('window:hashchange')
  navigate(){
    const route = location.hash.slice(1);
    const next = tabs.find(t=>t.id===route)?.id ?? 'accueil';
    this.page.set(next);
    this.error.set(''); this.filter.set('all'); this.search.set('');
    this.panel()?.nativeElement.close();
    if(next==='reglages' && this.dashboard()) this.settings.set({...this.dashboard()!.settings});
    this.changePeriod(24,0);
    window.scrollTo(0,0);
  }

  changePeriod(hours:number,room = this.roomId()){
    this.period.set(hours); this.roomId.set(room); this.offset.set(0);
    this.history.set([]); this.historyError.set(false);
    this.reload();
  }

  async reload(manual=false){
    const request = ++this.serial;
    this.busy = true;
    if(manual) this.refreshing.set(true);
    const page = this.page();
    const withHistory = page==='accueil' || page==='historique';
    const room = this.roomId() ? '&roomId='+this.roomId() : '';
    const [dashboard,samples] = await Promise.allSettled([
      api<Dashboard>('dashboard'),
      withHistory ? api<Sample[]>('history?hours='+this.period()+room) : Promise.resolve([])
    ]);
    if(request!==this.serial) return;
    if(dashboard.status==='fulfilled'){
      this.dashboard.set(dashboard.value);
      if(!this.settings()) this.settings.set({...dashboard.value.settings});
    }
    this.disconnected.set(dashboard.status==='rejected');
    this.historyError.set(samples.status==='rejected');
    if(samples.status==='fulfilled') {
      this.history.set(samples.value);
      if(this.offset()>=samples.value.length) this.offset.set(0);
    }
    this.loading.set(false); this.busy = false;
    if(manual && dashboard.status==='fulfilled') this.notify('Données actualisées');
    window.setTimeout(()=>this.refreshing.set(false),450);
  }

  open(id:number){
    this.error.set(''); this.selection.set(id);
    this.panel()?.nativeElement.showModal();
  }
  notify(message:string){
    this.feedback.set(message);
    clearTimeout(this.feedbackTimer);
    this.feedbackTimer=window.setTimeout(()=>this.feedback.set(''),3100);
  }
  async command(room:Room,mode:Mode,device?:'ac'|'light'){
    if(this.saving()) return;
    this.saving.set(true); this.error.set('');
    try {
      await api('rooms/'+room.id,{mode,light:device==='light'?!room.light:room.light,ac:device==='ac'?!room.ac:room.ac});
      await this.reload();
      this.notify(mode==='AUTO'?'Automatisation réactivée':'Commande envoyée à la salle '+num(room.id));
    } catch {
      this.error.set('Commande non confirmée. Vérifiez la connexion de la salle et son état avant de réessayer.');
      await this.reload();
    } finally {this.saving.set(false);}
  }
  edit(field:keyof Settings,value:number){
    this.settings.update(current=>({...current!,[field]:value}));
  }
  valid = computed(()=> limits.every(rule=>{
    const value = this.settings()?.[rule.key];
    return value!==undefined && Number.isInteger(value) && value>=rule.min && value<=rule.max;
  }));
  async save(e:Event){
    e.preventDefault();
    if(!this.valid() || this.saving()) return;
    this.saving.set(true); this.error.set('');
    try {
      await api('settings',this.settings()!);
      await this.reload(); this.notify('Paramètres enregistrés');
    } catch { this.error.set('Impossible d’enregistrer les paramètres. Vérifiez la connexion et les valeurs.'); }
    finally {this.saving.set(false);}
  }
  exportCsv(){
    const rows = this.page()==='salles' ?
      [['Salle','Date UTC','Connexion','Présence','Température °C','Éclairement lux','Puissance W','Éclairage','Climatisation','Mode'],
      ...this.filtered().map(r=>[num(r.id),this.dashboard()?.at,r.online?'En ligne':'Hors ligne',
        ...(r.online?[+r.occupied,fmt(r.temperature,2),fmt(r.lux,0),fmt(r.powerW,1),+r.light,+r.ac]:['','','','','','']),r.mode])] :
      [['Date UTC','Périmètre','Puissance W','Salles occupées','Température °C','Éclairement lux','Source'],
        ...this.history().map(p=>[p.at,this.roomId()?'Salle '+num(this.roomId()):'Bâtiment A',
        fmt(p.powerW,2),p.occupied,fmt(p.temperature,2),fmt(p.lux,1),
        isSeed(p.at,this.dashboard()?.seededUntil??null)?'Historique initial':'Capteurs simulés'])];
    const url = URL.createObjectURL(new Blob(['\uFEFF'+rows.map(row=>row.join(';')).join('\r\n')],{type:'text/csv;charset=utf-8'}));
    const link = document.createElement('a');
    link.href=url; link.download='voltcampus-'+this.page()+'-'+new Date().toISOString().slice(0,10)+'.csv';
    link.click();
    setTimeout(()=>URL.revokeObjectURL(url),5000);
  }
}

bootstrapApplication(App,{providers:[provideZonelessChangeDetection(), importProvidersFrom(
  LucideAngularModule.pick({Activity, ArrowDownToLine,ArrowRight,Building2,CalendarDays,ChartNoAxesCombined,
    Check,ChevronDown,ChevronLeft,ChevronRight,CircleAlert,Clock3,DoorOpen,Gauge,History,Info,LayoutDashboard,
    Lightbulb,RefreshCw,Search,Settings2,Snowflake,Sun,Thermometer,Users,X,Zap})
)]}).catch(console.error);
