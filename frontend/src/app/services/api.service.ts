import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { DocumentInfo } from '../models/document-info.model';
import { ConfirmResponse, EnforcerMessage } from '../models/policy-chunk.model';
import { AgentResponse, SessionStateResponse, StartSessionRequest, ToolResultRequest } from '../models/session.model';

/**
 * Central HTTP client for all backend API calls.
 *
 * Injected at the root level so a single instance is shared across all
 * components that need backend communication.
 */
@Injectable({ providedIn: 'root' })
export class ApiService {

  private readonly baseUrl = 'http://localhost:8080/api';

  constructor(private http: HttpClient) {
  }

  // -------------------------------------------------------------------------
  // Document (Setup) endpoints
  // -------------------------------------------------------------------------

  getDocuments(): Observable<DocumentInfo[]> {
    return this.http.get<DocumentInfo[]>(`${this.baseUrl}/documents`);
  }

  uploadDocument(file: File): Observable<DocumentInfo> {
    const formData = new FormData();
    formData.append('file', file, file.name);
    return this.http.post<DocumentInfo>(`${this.baseUrl}/documents`, formData);
  }

  deleteDocument(name: string): Observable<void> {
    return this.http.delete<void>(`${this.baseUrl}/documents/${encodeURIComponent(name)}`);
  }

  createEmbeddings(): Observable<{ status: string; chunkCount: number }> {
    return this.http.post<{ status: string; chunkCount: number }>(
      `${this.baseUrl}/embeddings/create`,
      {}
    );
  }

  getEmbeddingStatus(): Observable<{ exists: boolean; chunkCount?: number }> {
    return this.http.get<{ exists: boolean; chunkCount?: number }>(
      `${this.baseUrl}/embeddings/status`
    );
  }

  // -------------------------------------------------------------------------
  // Enforcer endpoints
  // -------------------------------------------------------------------------

  startEnforcer(prompt: string): Observable<EnforcerMessage> {
    return this.http.post<EnforcerMessage>(`${this.baseUrl}/enforcer/start`, { prompt });
  }

  sendEnforcerMessage(sessionId: string, message: string): Observable<EnforcerMessage> {
    return this.http.post<EnforcerMessage>(`${this.baseUrl}/enforcer/message`, {
      sessionId,
      message,
    });
  }

  confirmEnforcer(sessionId: string): Observable<ConfirmResponse> {
    return this.http.post<ConfirmResponse>(`${this.baseUrl}/enforcer/confirm`, { sessionId });
  }

  // -------------------------------------------------------------------------
  // Session endpoints
  // -------------------------------------------------------------------------

  startSession(request: StartSessionRequest): Observable<AgentResponse> {
    return this.http.post<AgentResponse>(`${this.baseUrl}/session/start`, request);
  }

  submitToolResult(sessionId: string, request: ToolResultRequest): Observable<any> {
    return this.http.post<any>(
      `${this.baseUrl}/session/${sessionId}/tool-result`,
      request
    );
  }

  getSessionState(sessionId: string): Observable<SessionStateResponse> {
    return this.http.get<SessionStateResponse>(`${this.baseUrl}/session/${sessionId}`);
  }
}
