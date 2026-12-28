export type Mode = 'AUTO' | 'MANUAL';
export type Page = 'accueil' | 'salles' | 'historique' | 'reglages';

export interface Settings {
  vacancySeconds: number;
  temperatureC: number;
  minLux: number;
  peakW: number;
}

export interface Room {
  id: number;
  occupied: boolean;
  temperature: number;
  lux: number;
  powerW: number;
  light: boolean;
  ac: boolean;
  mode: Mode;
  deferred: boolean;
  online: boolean;
}

export interface Sample {
  at: string;
  powerW: number;
  occupied: number;
  temperature: number;
  lux: number;
}

export interface Dashboard {
  at: string;
  rooms: Room[];
  settings: Settings;
  forecast: { powerW: number; maeW: number; trainingRows: number; at: string } | null;
  seededUntil: string | null;
}

export const fmt = (v: number, digits = 1) =>
  v.toLocaleString('fr-FR', { minimumFractionDigits: digits, maximumFractionDigits: digits });

export const num = (n: number) => String(n).padStart(2,'0');
export const time = (at: string | number, seconds = false) =>
  new Date(at).toLocaleTimeString('fr-FR', {hour:'2-digit', minute:'2-digit', second: seconds ? '2-digit' : undefined});
export const date = (at: string | number) =>
  new Date(at).toLocaleDateString('fr-FR', {day:'2-digit', month:'2-digit'});
export const isSeed = (at: string, until: string | null) => !!until && Date.parse(at) <= Date.parse(until);
