import { Routes } from '@angular/router';

export const routes: Routes = [
  { path: '', redirectTo: 'setup', pathMatch: 'full' },
  {
    path: 'setup',
    loadComponent: () =>
      import('./setup/setup.component').then(m => m.SetupComponent),
  },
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
