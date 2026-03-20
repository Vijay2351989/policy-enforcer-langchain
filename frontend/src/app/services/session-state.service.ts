import { Injectable } from '@angular/core';
import { AgentResponse, PolicyCheckCall, SessionTurnEntry, TimelineStep } from '../models/session.model';

@Injectable({ providedIn: 'root' })
export class SessionStateService {
  sessionId: string | null = null;
  goal: string = '';
  enforcerSessionId: string = '';
  currentResponse: AgentResponse | null = null;
  timelineSteps: TimelineStep[] = [];
  activePolicyChunks: any[] = [];
  activePolicySources: string[] = [];
  systemPrompt: string = '';
  policyCheckerSystemPrompt: string = '';
  agentTurns: SessionTurnEntry[] = [];
  mode: 'lenient' | 'strict' = 'strict';
  policyCheckCalls: PolicyCheckCall[] = [];
  showFullPrompt: boolean = false;
  autoExecuteEnabled: boolean = true;
  showStartForm: boolean = true;
  clarificationAnswer: string = '';

  clear(): void {
    this.sessionId = null;
    this.goal = '';
    this.enforcerSessionId = '';
    this.currentResponse = null;
    this.timelineSteps = [];
    this.activePolicyChunks = [];
    this.activePolicySources = [];
    this.mode = 'strict';
    this.systemPrompt = '';
    this.policyCheckerSystemPrompt = '';
    this.agentTurns = [];
    this.policyCheckCalls = [];
    this.showFullPrompt = false;
    this.autoExecuteEnabled = true;
    this.showStartForm = true;
    this.clarificationAnswer = '';
  }
}
