import { Injectable } from '@angular/core';
import { AgentDecision, ChatMessage, EnforcerAgentState, PolicyBrief, TurnEntry } from '../models/policy-chunk.model';

@Injectable({ providedIn: 'root' })
export class EnforcerStateService {
  sessionId: string = '';
  briefs: PolicyBrief[] = [];
  messages: ChatMessage[] = [];
  turns: TurnEntry[] = [];
  currentState: EnforcerAgentState | null = null;

  get hasSession(): boolean {
    return !!this.sessionId;
  }

  clear(): void {
    this.sessionId = '';
    this.briefs = [];
    this.messages = [];
    this.turns = [];
    this.currentState = null;
  }
}
