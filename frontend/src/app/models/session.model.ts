// Re-export the canonical agent response types so session-specific code
// can import from a single location.
export type { AgentStateType, ToolDefinition, AgentResponse } from './agent-response.model';

import type { AgentResponse, AgentStateType } from './agent-response.model';

// ---------------------------------------------------------------------------
// Session state response (GET /api/session/{id})
// ---------------------------------------------------------------------------

export interface SessionStateResponse {
  sessionId: string;
  goal: string;
  state: AgentStateType;
  historySize: number;
  policyChunkCount: number;
  lastResponse: AgentResponse;
  systemPrompt?: string;
  policyCheckerSystemPrompt?: string;
}

// ---------------------------------------------------------------------------
// Policy check call audit entry (from backend GET /api/session/{id})
// ---------------------------------------------------------------------------

export interface PolicyCheckCall {
  toolName: string;
  prompt: string;
  verdict: string;
  timestamp: string;
}

// ---------------------------------------------------------------------------
// Per-turn agent decision (local UI model — not from backend)
// ---------------------------------------------------------------------------

export interface SessionTurnEntry {
  turn: number;
  triggerMessage: string;
  state: AgentStateType;
  toolName: string | null;
  toolInput: Record<string, unknown> | null;
  message: string;
}

// ---------------------------------------------------------------------------
// Timeline step (local UI model — not from backend)
// ---------------------------------------------------------------------------

export interface TimelineStep {
  toolName: string;
  toolDescription: string;
  inputs: Record<string, unknown>;
  result: Record<string, unknown>;
  timestamp: Date;
  success: boolean;
}

// ---------------------------------------------------------------------------
// Start request / response
// ---------------------------------------------------------------------------

export interface StartSessionRequest {
  goal: string;
  enforcerSessionId: string;
  mode: 'lenient' | 'strict';
}

// ---------------------------------------------------------------------------
// Tool result request
// ---------------------------------------------------------------------------

export interface ToolResultRequest {
  toolName: string;
  result: Record<string, unknown>;
}
