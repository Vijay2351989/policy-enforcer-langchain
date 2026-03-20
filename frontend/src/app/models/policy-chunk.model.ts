export type EnforcerAgentState = 'EXECUTE' | 'CLARIFICATION' | 'UNABLE' | 'COMPLETE';

export interface PolicyChunk {
  id: string;
  content: string;
  source: string;
  relevanceScore: number;
}

export interface PolicyBrief {
  id: string;
  documentReference: string;
  chunk: string;
  relevanceScore: number;
  summary?: string;
}

export interface AgentDecision {
  searchQueries: string[] | null;
  addResults: boolean;
  remove: string[] | null;
  customAdd: string[] | null;
  state: string;
  message: string;
}

export interface EnforcerMessage {
  sessionId: string;
  briefs: PolicyBrief[];
  message: string;
  state: EnforcerAgentState;
  agentResponse?: AgentDecision;
}

export interface ConfirmResponse {
  sessionId: string;
  confirmedCount: number;
  message: string;
}

export interface ChatMessage {
  role: 'user' | 'assistant';
  content: string;
}

export interface TurnEntry {
  turn: number;
  userMessage: string;
  agentDecision: AgentDecision | null;
}
