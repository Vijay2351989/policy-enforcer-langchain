import {
  Component,
  OnDestroy,
  OnInit,
  inject,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { ApiService } from '../services/api.service';
import {
  AgentResponse,
  AgentStateType,
  PolicyCheckCall,
  SessionTurnEntry,
  TimelineStep,
} from '../models/session.model';
import { SessionStateService } from '../services/session-state.service';

/**
 * Session component — ReAct agent onboarding orchestration UI.
 *
 * Layout: three-column split.
 *  - Left (25%): goal card + active policies list
 *  - Center (50%): vertical execution timeline
 *  - Right (25%): current agent action panel with auto-execute support
 *
 * Flow:
 *  1. If no sessionId query param: show start form → user enters goal and
 *     optional enforcerSessionId → calls startSession → updates URL.
 *  2. With sessionId: display the three-column execution UI.
 *  3. When agent returns EXECUTE: 1.5s timer fires, calls submitToolResult
 *     with { auto: true } → backend generates realistic mock result →
 *     returns next agent decision → UI updates.
 *  4. Pausing auto-execute lets the user click "Execute" manually.
 *  5. Terminal states COMPLETE and UNABLE stop the loop.
 */
@Component({
  selector: 'app-session',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './session.component.html',
  styleUrls: ['./session.component.scss'],
})
export class SessionComponent implements OnInit, OnDestroy {

  private api = inject(ApiService);
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private sessionState = inject(SessionStateService);

  // -------------------------------------------------------------------------
  // Transient UI state — not persisted to service
  // -------------------------------------------------------------------------

  /** Loading state to prevent duplicate submissions. */
  loading: boolean = false;

  /** Error message to surface to the user. */
  errorMessage: string | null = null;

  /** Controls the policy-checker prompt accordion (not persisted across navigation). */
  showPolicyCheckerPrompt: boolean = false;

  /** Tracks which policy check call entries are expanded (index → expanded). */
  expandedPolicyChecks: Set<number> = new Set();

  private autoExecuteTimer: ReturnType<typeof setTimeout> | null = null;

  // Expose enum to template
  readonly AgentStateType = {
    EXECUTE: 'EXECUTE' as AgentStateType,
    CLARIFICATION: 'CLARIFICATION' as AgentStateType,
    COMPLETE: 'COMPLETE' as AgentStateType,
    UNABLE: 'UNABLE' as AgentStateType,
  };

  // -------------------------------------------------------------------------
  // Delegating getters/setters — template bindings remain unchanged
  // -------------------------------------------------------------------------

  get sessionId(): string | null { return this.sessionState.sessionId; }
  set sessionId(v: string | null) { this.sessionState.sessionId = v; }

  get goal(): string { return this.sessionState.goal; }
  set goal(v: string) { this.sessionState.goal = v; }

  get enforcerSessionId(): string { return this.sessionState.enforcerSessionId; }
  set enforcerSessionId(v: string) { this.sessionState.enforcerSessionId = v; }

  get currentResponse(): AgentResponse | null { return this.sessionState.currentResponse; }
  set currentResponse(v: AgentResponse | null) { this.sessionState.currentResponse = v; }

  get timelineSteps(): TimelineStep[] { return this.sessionState.timelineSteps; }
  set timelineSteps(v: TimelineStep[]) { this.sessionState.timelineSteps = v; }

  get activePolicyChunks(): any[] { return this.sessionState.activePolicyChunks; }
  set activePolicyChunks(v: any[]) { this.sessionState.activePolicyChunks = v; }

  get activePolicySources(): string[] { return this.sessionState.activePolicySources; }
  set activePolicySources(v: string[]) { this.sessionState.activePolicySources = v; }

  get systemPrompt(): string { return this.sessionState.systemPrompt; }
  set systemPrompt(v: string) { this.sessionState.systemPrompt = v; }

  get policyCheckerSystemPrompt(): string { return this.sessionState.policyCheckerSystemPrompt; }
  set policyCheckerSystemPrompt(v: string) { this.sessionState.policyCheckerSystemPrompt = v; }

  get agentTurns(): SessionTurnEntry[] { return this.sessionState.agentTurns; }
  set agentTurns(v: SessionTurnEntry[]) { this.sessionState.agentTurns = v; }

  get showFullPrompt(): boolean { return this.sessionState.showFullPrompt; }
  set showFullPrompt(v: boolean) { this.sessionState.showFullPrompt = v; }

  get autoExecuteEnabled(): boolean { return this.sessionState.autoExecuteEnabled; }
  set autoExecuteEnabled(v: boolean) { this.sessionState.autoExecuteEnabled = v; }

  get showStartForm(): boolean { return this.sessionState.showStartForm; }
  set showStartForm(v: boolean) { this.sessionState.showStartForm = v; }

  get clarificationAnswer(): string { return this.sessionState.clarificationAnswer; }
  set clarificationAnswer(v: string) { this.sessionState.clarificationAnswer = v; }

  get policyCheckCalls(): PolicyCheckCall[] { return this.sessionState.policyCheckCalls; }
  set policyCheckCalls(v: PolicyCheckCall[]) { this.sessionState.policyCheckCalls = v; }

  get mode(): 'lenient' | 'strict' { return this.sessionState.mode; }
  set mode(v: 'lenient' | 'strict') { this.sessionState.mode = v; }

  // -------------------------------------------------------------------------
  // Lifecycle
  // -------------------------------------------------------------------------

  ngOnInit(): void {
    const params = this.route.snapshot.queryParams;
    const sessionIdParam = params['sessionId'];
    const enforcerSessionIdParam = params['enforcerSessionId'];

    // Arriving from enforcer with a new policy context but no existing session —
    // always clear state and show the start form so the user can enter a fresh goal.
    if (enforcerSessionIdParam && !sessionIdParam) {
      this.sessionState.clear();
      this.enforcerSessionId = enforcerSessionIdParam;
      this.showStartForm = true;
      return;
    }

    if (enforcerSessionIdParam) {
      this.enforcerSessionId = enforcerSessionIdParam;
    }

    if (sessionIdParam && sessionIdParam !== this.sessionState.sessionId) {
      // URL has a session ID different from what we have in memory → load it
      this.sessionId = sessionIdParam;
      this.loadExistingSession(sessionIdParam);
    } else if (this.sessionState.sessionId) {
      // Returning to this page — session already in memory, just resume
      this.showStartForm = false;
      if (this.currentResponse?.state === 'EXECUTE' && !this.loading && this.autoExecuteEnabled
          && this.currentResponse?.tool?.name !== 'ask_clarification') {
        this.scheduleAutoExecute();
      }
    } else {
      this.showStartForm = true;
    }
  }

  ngOnDestroy(): void {
    this.clearAutoExecuteTimer();
  }

  // -------------------------------------------------------------------------
  // Start form
  // -------------------------------------------------------------------------

  onStartSession(): void {
    const goalText = this.goal.trim();
    if (!goalText || this.loading) {
      return;
    }

    this.loading = true;
    this.errorMessage = null;

    this.api.startSession({
      goal: goalText,
      enforcerSessionId: this.enforcerSessionId.trim(),
      mode: this.mode,
    }).subscribe({
      next: (response: any) => {
        this.sessionId = response.sessionId;
        this.showStartForm = false;
        this.loading = false;

        // Always overwrite active policies — clears stale state when 0 policies returned
        this.activePolicyChunks = response.policyChunks ?? [];
        this.activePolicySources = [...new Set<string>(
          (response.policyChunks ?? []).map((c: any) => c.source as string)
        )];

        // Capture both system prompts inline — the start response now includes them
        // so we avoid a redundant GET /api/session/{id} round-trip.
        if (response.systemPrompt) {
          this.systemPrompt = response.systemPrompt;
        }
        if ((response as any).policyCheckerSystemPrompt) {
          this.policyCheckerSystemPrompt = (response as any).policyCheckerSystemPrompt;
        }

        // Update URL to reflect the active session without a full navigation
        this.router.navigate([], {
          relativeTo: this.route,
          queryParams: { sessionId: response.sessionId },
          queryParamsHandling: 'merge',
          replaceUrl: true,
        });

        this.applyResponse(response);

        // Record the first agent turn
        this.agentTurns = [...this.agentTurns, {
          turn: this.agentTurns.length + 1,
          triggerMessage: goalText,
          state: response.state,
          toolName: response.tool?.name ?? null,
          toolInput: response.toolInput ?? null,
          message: response.message ?? '',
        }];
      },
      error: (err) => {
        this.handleError(err);
      },
    });
  }

  onGoalKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) {
      event.preventDefault();
      this.onStartSession();
    }
  }

  // -------------------------------------------------------------------------
  // Tool execution
  // -------------------------------------------------------------------------

  /**
   * Submits the auto-execute signal to the backend. The backend resolves the
   * tool inputs from its last response and runs the mock tool executor.
   */
  onExecute(): void {
    if (!this.sessionId || !this.currentResponse || this.loading) {
      return;
    }

    // Capture toolName before the subscribe so it is available in the closure
    // regardless of any state changes that occur while the request is in-flight.
    const toolName = this.currentResponse!.tool!.name;
    if (!toolName) {
      return;
    }

    this.clearAutoExecuteTimer();
    this.loading = true;
    this.errorMessage = null;

    // ask_clarification carries the user's typed answer; all other tools use auto-execute.
    const result = toolName === 'ask_clarification'
      ? { answer: this.clarificationAnswer }
      : { auto: true };

    if (toolName === 'ask_clarification') {
      this.clarificationAnswer = '';
    }

    this.api.submitToolResult(this.sessionId, { toolName, result }).subscribe({
      next: (response) => {
        this.loading = false;

        if (response.policyCheckCalls) {
          this.policyCheckCalls = response.policyCheckCalls;
        }

        // Record the completed step in the timeline before updating state
        this.recordTimelineStep(this.currentResponse!, response);
        this.applyResponse(response);

        // Record this agent turn
        this.agentTurns = [...this.agentTurns, {
          turn: this.agentTurns.length + 1,
          triggerMessage: 'Tool ' + toolName + ' result',
          state: response.state,
          toolName: response.tool?.name ?? null,
          toolInput: response.toolInput ?? null,
          message: response.message ?? '',
        }];
      },
      error: (err) => {
        this.handleError(err);
      },
    });
  }

  onToggleAutoExecute(): void {
    this.autoExecuteEnabled = !this.autoExecuteEnabled;

    if (!this.autoExecuteEnabled) {
      this.clearAutoExecuteTimer();
    } else if (this.currentResponse?.state === 'EXECUTE' && !this.loading) {
      this.scheduleAutoExecute();
    }
  }

  // -------------------------------------------------------------------------
  // CLARIFICATION answer submission
  // -------------------------------------------------------------------------

  onSubmitClarification(): void {
    const answer = this.clarificationAnswer.trim();
    if (!answer || !this.sessionId || this.loading) {
      return;
    }

    this.loading = true;
    this.errorMessage = null;

    this.api.submitToolResult(this.sessionId, {
      toolName: 'user_clarification',
      result: { userAnswer: answer, question: this.currentResponse?.message ?? '' },
    }).subscribe({
      next: (response) => {
        this.loading = false;
        this.clarificationAnswer = '';
        if (response.policyCheckCalls) {
          this.policyCheckCalls = response.policyCheckCalls;
        }
        this.applyResponse(response);
        this.agentTurns = [...this.agentTurns, {
          turn: this.agentTurns.length + 1,
          triggerMessage: 'Clarification answered',
          state: response.state,
          toolName: response.tool?.name ?? null,
          toolInput: response.toolInput ?? null,
          message: response.message ?? '',
        }];
      },
      error: (err) => {
        this.handleError(err);
      },
    });
  }

  // -------------------------------------------------------------------------
  // New Session
  // -------------------------------------------------------------------------

  onNewSession(): void {
    this.clearAutoExecuteTimer();
    this.sessionState.clear();
    // clear() resets showStartForm to true, so the start form will appear
  }

  // -------------------------------------------------------------------------
  // Template helpers
  // -------------------------------------------------------------------------

  stateBadgeClass(state: AgentStateType): string {
    switch (state) {
      case 'EXECUTE': return 'badge-execute';
      case 'CLARIFICATION': return 'badge-clarification';
      case 'COMPLETE': return 'badge-complete';
      case 'UNABLE': return 'badge-unable';
    }
  }

  stateLabel(state: AgentStateType): string {
    switch (state) {
      case 'EXECUTE': return 'Executing';
      case 'CLARIFICATION': return 'Clarification Needed';
      case 'COMPLETE': return 'Complete';
      case 'UNABLE': return 'Unable to Proceed';
    }
  }

  sourceBadgeClass(source: string): string {
    const lower = source.toLowerCase();
    if (lower.includes('security')) return 'badge-security';
    if (lower.includes('hr')) return 'badge-hr';
    if (lower.includes('it') || lower.includes('provisioning')) return 'badge-it';
    if (lower.includes('data') || lower.includes('privacy')) return 'badge-privacy';
    return 'badge-default';
  }

  toolInputEntries(toolInput: Record<string, unknown> | null): Array<{ key: string; value: string }> {
    if (!toolInput) return [];
    return Object.entries(toolInput).map(([key, value]) => ({
      key,
      value: String(value),
    }));
  }

  resultEntries(result: Record<string, unknown>): Array<{ key: string; value: string }> {
    return Object.entries(result).map(([key, value]) => ({
      key,
      value: typeof value === 'object' ? JSON.stringify(value) : String(value),
    }));
  }

  isTerminal(): boolean {
    return this.currentResponse?.state === 'COMPLETE' || this.currentResponse?.state === 'UNABLE';
  }

  /** Returns agent turns in reverse-chronological order so the most recent is at the top. */
  get reversedTurns(): SessionTurnEntry[] {
    return [...this.agentTurns].reverse();
  }

  /**
   * Maps an agent state string to a CSS class for the per-turn state pill.
   * Mirrors the pill variant naming used in the SCSS (.s-state-pill variants).
   */
  statePillClass(state: string): string {
    switch (state) {
      case 'EXECUTE':       return 'pill--execute';
      case 'CLARIFICATION': return 'pill--clarification';
      case 'UNABLE':        return 'pill--unable';
      case 'COMPLETE':      return 'pill--complete';
      default:              return '';
    }
  }

  // -------------------------------------------------------------------------
  // Private helpers
  // -------------------------------------------------------------------------

  private loadExistingSession(sessionId: string): void {
    this.loading = true;
    this.api.getSessionState(sessionId).subscribe({
      next: (state: any) => {
        this.goal = state.goal;
        this.loading = false;
        this.showStartForm = false;

        if (state.policyChunks?.length) {
          this.activePolicyChunks = state.policyChunks;
          this.activePolicySources = [...new Set<string>(
            state.policyChunks.map((c: any) => c.source as string)
          )];
        }

        if (state.systemPrompt) {
          this.systemPrompt = state.systemPrompt;
        }

        if (state.policyCheckerSystemPrompt) {
          this.policyCheckerSystemPrompt = state.policyCheckerSystemPrompt;
        }

        if (state.policyCheckCalls?.length) {
          this.policyCheckCalls = state.policyCheckCalls;
        }

        if (state.lastResponse) {
          this.applyResponse(state.lastResponse);
        }
      },
      error: (err) => {
        this.handleError(err);
        this.showStartForm = true;
        this.sessionId = null;
      },
    });
  }

  private applyResponse(response: AgentResponse): void {
    this.currentResponse = response;

    if (response.state === 'EXECUTE') {
      this.clearAutoExecuteTimer();

      // Never auto-execute ask_clarification — it requires the user to type an answer.
      if (this.autoExecuteEnabled && response.tool?.name !== 'ask_clarification') {
        this.scheduleAutoExecute();
      }
    }
  }

  private scheduleAutoExecute(): void {
    this.clearAutoExecuteTimer();
    this.autoExecuteTimer = setTimeout(() => {
      this.onExecute();
    }, 1500);
  }

  private clearAutoExecuteTimer(): void {
    if (this.autoExecuteTimer !== null) {
      clearTimeout(this.autoExecuteTimer);
      this.autoExecuteTimer = null;
    }
  }

  /**
   * Records the just-completed step into the timeline before the response
   * advances to the next step.
   */
  private recordTimelineStep(completedResponse: AgentResponse, _nextResponse: AgentResponse): void {
    if (!completedResponse.tool || !completedResponse.toolInput) {
      return;
    }

    const step: TimelineStep = {
      toolName: completedResponse.tool.name,
      toolDescription: completedResponse.tool.description,
      inputs: completedResponse.toolInput,
      result: {},    // result comes back from backend in next turn; we record what we sent
      timestamp: new Date(),
      success: true,
    };

    // Setter delegation ensures the service array is updated
    this.timelineSteps = [...this.timelineSteps, step];
  }

  private handleError(err: unknown): void {
    console.error('Session API error', err);
    this.loading = false;
    this.clearAutoExecuteTimer();

    let message = 'An unexpected error occurred. Please try again.';
    if (err && typeof err === 'object' && 'error' in err) {
      const apiErr = (err as { error?: { error?: string } }).error;
      if (apiErr?.error) {
        message = apiErr.error;
      }
    }
    this.errorMessage = message;
  }
}
