export type AgentStateType = 'EXECUTE' | 'CLARIFICATION' | 'COMPLETE' | 'UNABLE';

export interface ToolDefinition {
  name: string;
  description: string;
  inputSchema: Record<string, unknown>;
}

export interface AgentResponse {
  state: AgentStateType;
  tool: ToolDefinition | null;
  toolInput: Record<string, unknown> | null;
  message: string;
  sessionId: string;
}
