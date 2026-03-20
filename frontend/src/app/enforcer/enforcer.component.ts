import {
  AfterViewChecked,
  Component,
  ElementRef,
  inject,
  ViewChild,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiService } from '../services/api.service';
import { AgentDecision, ChatMessage, EnforcerAgentState, PolicyBrief, TurnEntry } from '../models/policy-chunk.model';
import { EnforcerStateService } from '../services/enforcer-state.service';
import { SessionStateService } from '../services/session-state.service';

/**
 * Enforcer component — RAG-based conversational policy refinement.
 *
 * Layout: two-panel split.
 *  - Left panel (40%): active policy constraint cards with per-card remove,
 *    confirm button, and confirmed overlay.
 *  - Right panel (60%): scrollable chat history with user/assistant bubbles
 *    and a text input.
 *
 * Flow:
 *  1. User types their onboarding goal → startEnforcer() called → initial
 *     chunks populate the left panel.
 *  2. Subsequent messages refine the chunk list via sendEnforcerMessage().
 *  3. Confirm button calls confirmEnforcer() then navigates to /session.
 */
@Component({
  selector: 'app-enforcer',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './enforcer.component.html',
  styleUrls: ['./enforcer.component.scss'],
})
export class EnforcerComponent implements AfterViewChecked {

  @ViewChild('chatScroll') private chatScroll!: ElementRef<HTMLDivElement>;

  private api = inject(ApiService);
  private router = inject(Router);
  private enforcerState = inject(EnforcerStateService);
  private sessionState = inject(SessionStateService);

  // Transient UI state — not persisted to service
  loading: boolean = false;
  inputMessage: string = '';

  /** Tracks whether the chat viewport needs to scroll to the bottom. */
  private shouldScrollToBottom = false;

  // -------------------------------------------------------------------------
  // Delegating getters/setters — template bindings remain unchanged
  // -------------------------------------------------------------------------

  get sessionId(): string { return this.enforcerState.sessionId; }
  set sessionId(v: string) { this.enforcerState.sessionId = v; }

  get briefs(): PolicyBrief[] { return this.enforcerState.briefs; }
  set briefs(v: PolicyBrief[]) { this.enforcerState.briefs = v; }

  get messages(): ChatMessage[] { return this.enforcerState.messages; }
  set messages(v: ChatMessage[]) { this.enforcerState.messages = v; }

  get turns(): TurnEntry[] { return this.enforcerState.turns; }
  set turns(v: TurnEntry[]) { this.enforcerState.turns = v; }

  get currentState(): EnforcerAgentState | null { return this.enforcerState.currentState; }
  set currentState(v: EnforcerAgentState | null) { this.enforcerState.currentState = v; }

  // -------------------------------------------------------------------------
  // Lifecycle
  // -------------------------------------------------------------------------

  ngAfterViewChecked(): void {
    if (this.shouldScrollToBottom) {
      this.scrollChatToBottom();
      this.shouldScrollToBottom = false;
    }
  }

  // -------------------------------------------------------------------------
  // Event handlers
  // -------------------------------------------------------------------------

  onSend(): void {
    const text = this.inputMessage.trim();
    if (!text || this.loading) {
      return;
    }

    this.pushMessage('user', text);
    this.inputMessage = '';
    this.loading = true;
    this.shouldScrollToBottom = true;

    if (!this.sessionId) {
      this.api.startEnforcer(text).subscribe({
        next: (response) => {
          this.sessionId = response.sessionId;
          this.briefs = response.briefs;
          this.currentState = response.state;
          this.pushMessage('assistant', response.message);
          this.turns.push({
            turn: this.turns.length + 1,
            userMessage: text,
            agentDecision: response.agentResponse ?? null,
          });
          this.loading = false;
          this.shouldScrollToBottom = true;
        },
        error: (err) => {
          this.handleError(err);
        },
      });
    } else {
      this.api.sendEnforcerMessage(this.sessionId, text).subscribe({
        next: (response) => {
          this.briefs = response.briefs;
          this.currentState = response.state;
          this.pushMessage('assistant', response.message);
          this.turns.push({
            turn: this.turns.length + 1,
            userMessage: text,
            agentDecision: response.agentResponse ?? null,
          });
          this.loading = false;
          this.shouldScrollToBottom = true;
          if (response.state === 'COMPLETE') {
            // Persist enforcer session into session state so SessionComponent
            // can pick it up without requiring URL query params.
            this.sessionState.enforcerSessionId = this.sessionId;
            this.sessionState.showStartForm = true;
            setTimeout(() => {
              this.router.navigate(['/session'], {
                queryParams: { enforcerSessionId: this.sessionId },
              });
            }, 1500);
          }
        },
        error: (err) => {
          this.handleError(err);
        },
      });
    }
  }

  onInputKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      this.onSend();
    }
  }

  /** Resets enforcer state so the user can start a fresh policy selection. */
  onNewSession(): void {
    this.enforcerState.clear();
    // Intentionally no navigation — component resets in place
  }

  // -------------------------------------------------------------------------
  // Template helpers
  // -------------------------------------------------------------------------

  formatScore(score: number): string {
    return (score * 100).toFixed(0) + '%';
  }

  sourceBadgeClass(documentReference: string): string {
    const lower = documentReference.toLowerCase();
    if (lower.includes('security')) return 'badge-security';
    if (lower.includes('hr')) return 'badge-hr';
    if (lower.includes('it') || lower.includes('provisioning')) return 'badge-it';
    if (lower.includes('data') || lower.includes('privacy')) return 'badge-privacy';
    if (lower === 'user-defined') return 'badge-user';
    return 'badge-default';
  }

  /** Returns turns in reverse order (newest first) for the Agent Decisions panel. */
  get reversedTurns(): TurnEntry[] {
    return [...this.turns].reverse();
  }

  /** Returns the CSS modifier class for a state pill in the Agent Decisions panel. */
  statePillClass(state?: string): string {
    switch (state) {
      case 'EXECUTE':       return 'pill--execute';
      case 'CLARIFICATION': return 'pill--clarification';
      case 'UNABLE':        return 'pill--unable';
      case 'COMPLETE':      return 'pill--complete';
      default:              return '';
    }
  }

  /** Returns the BEM modifier class applied to the state bar element. */
  stateBarClass(): string {
    switch (this.currentState) {
      case 'EXECUTE':           return 'enforcer-state-bar--execute';
      case 'CLARIFICATION':     return 'enforcer-state-bar--clarification';
      case 'UNABLE':            return 'enforcer-state-bar--unable';
      case 'COMPLETE':  return 'enforcer-state-bar--execute';
      default:                  return '';
    }
  }

  /** Human-readable label shown inside the state bar. */
  stateLabel(): string {
    switch (this.currentState) {
      case 'EXECUTE':           return 'Agent is ready to execute';
      case 'CLARIFICATION':     return 'Needs clarification — please provide more detail';
      case 'UNABLE':            return 'Agent is unable to proceed with this request';
      case 'COMPLETE':  return 'Policy confirmed — redirecting to session…';
      default:                  return '';
    }
  }

  // -------------------------------------------------------------------------
  // Private helpers
  // -------------------------------------------------------------------------

  private pushMessage(role: 'user' | 'assistant', content: string): void {
    // this.messages delegates to enforcerState.messages; push mutates the same array
    this.messages.push({ role, content });
  }

  private handleError(err: unknown): void {
    console.error('Enforcer API error', err);
    let errorText = 'An unexpected error occurred. Please try again.';
    if (err && typeof err === 'object' && 'error' in err) {
      const apiErr = (err as { error?: { error?: string } }).error;
      if (apiErr?.error) {
        errorText = apiErr.error;
      }
    }
    this.pushMessage('assistant', errorText);
    this.loading = false;
    this.shouldScrollToBottom = true;
  }

  private scrollChatToBottom(): void {
    try {
      const el = this.chatScroll.nativeElement;
      el.scrollTop = el.scrollHeight;
    } catch {
      // ViewChild may not be available during SSR or early renders.
    }
  }
}
