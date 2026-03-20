import { PolicyChunk } from './policy-chunk.model';

export interface EnforcerMessage {
  sessionId: string;
  chunks: PolicyChunk[];
  message: string;
}
