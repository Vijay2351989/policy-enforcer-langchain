import { Routes } from '@angular/router';

export const routes: Routes = [
  { path: '', redirectTo: 'enforcer', pathMatch: 'full' },
  {
    path: 'enforcer',
    loadComponent: () =>
      import('./enforcer/enforcer.component').then(m => m.EnforcerComponent),
  },
  {
    path: 'session',
    loadComponent: () =>
      import('./session/session.component').then(m => m.SessionComponent),
  },
];
