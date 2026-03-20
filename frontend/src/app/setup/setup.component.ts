import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApiService } from '../services/api.service';
import { DocumentInfo } from '../models/document-info.model';

/**
 * Setup component — manages policy document upload/deletion and
 * vector embedding creation.
 *
 * Section 1 — Document Management:
 *   Lists all policy docs with name, size, and upload date.
 *   Supports file upload via file picker and deletion per row.
 *
 * Section 2 — Vector Store:
 *   Shows current embedding status and provides a button to
 *   rebuild embeddings from all docs in the docs/ folder.
 */
@Component({
  selector: 'app-setup',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './setup.component.html',
  styleUrls: ['./setup.component.scss'],
})
export class SetupComponent implements OnInit {

  private api = inject(ApiService);

  // -------------------------------------------------------------------------
  // Document section state
  // -------------------------------------------------------------------------

  documents: DocumentInfo[] = [];
  documentsLoading = false;
  uploadLoading = false;
  deletingName: string | null = null;
  documentError: string | null = null;
  uploadSuccess: string | null = null;

  // -------------------------------------------------------------------------
  // Embedding section state
  // -------------------------------------------------------------------------

  embeddingExists = false;
  embeddingChunkCount = 0;
  embeddingLoading = false;
  embeddingError: string | null = null;
  embeddingSuccess: string | null = null;

  // -------------------------------------------------------------------------
  // Lifecycle
  // -------------------------------------------------------------------------

  ngOnInit(): void {
    this.loadDocuments();
    this.loadEmbeddingStatus();
  }

  // -------------------------------------------------------------------------
  // Document methods
  // -------------------------------------------------------------------------

  loadDocuments(): void {
    this.documentsLoading = true;
    this.documentError = null;

    this.api.getDocuments().subscribe({
      next: (docs) => {
        this.documents = docs;
        this.documentsLoading = false;
      },
      error: (err) => {
        this.documentError = this.extractError(err, 'Failed to load documents.');
        this.documentsLoading = false;
      },
    });
  }

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    if (!input.files || input.files.length === 0) {
      return;
    }
    const file = input.files[0];
    // Reset the input so the same file can be selected again if needed
    input.value = '';
    this.uploadFile(file);
  }

  private uploadFile(file: File): void {
    this.uploadLoading = true;
    this.documentError = null;
    this.uploadSuccess = null;

    this.api.uploadDocument(file).subscribe({
      next: (saved) => {
        this.uploadLoading = false;
        this.uploadSuccess = `"${saved.name}" uploaded successfully.`;
        this.clearSuccessAfterDelay(() => { this.uploadSuccess = null; });
        this.loadDocuments();
      },
      error: (err) => {
        this.documentError = this.extractError(err, 'Upload failed.');
        this.uploadLoading = false;
      },
    });
  }

  deleteDocument(name: string): void {
    if (this.deletingName) {
      return;
    }
    this.deletingName = name;
    this.documentError = null;

    this.api.deleteDocument(name).subscribe({
      next: () => {
        this.deletingName = null;
        this.loadDocuments();
      },
      error: (err) => {
        this.documentError = this.extractError(err, `Failed to delete "${name}".`);
        this.deletingName = null;
      },
    });
  }

  // -------------------------------------------------------------------------
  // Embedding methods
  // -------------------------------------------------------------------------

  loadEmbeddingStatus(): void {
    this.api.getEmbeddingStatus().subscribe({
      next: (status) => {
        this.embeddingExists = status.exists;
        this.embeddingChunkCount = status.chunkCount ?? 0;
      },
      error: (err) => {
        console.error('Could not load embedding status', err);
      },
    });
  }

  createEmbeddings(): void {
    if (this.embeddingLoading) {
      return;
    }
    this.embeddingLoading = true;
    this.embeddingError = null;
    this.embeddingSuccess = null;

    this.api.createEmbeddings().subscribe({
      next: (result) => {
        this.embeddingLoading = false;
        this.embeddingExists = true;
        this.embeddingChunkCount = result.chunkCount;
        this.embeddingSuccess =
          `Embeddings created successfully — ${result.chunkCount} chunks indexed.`;
        this.clearSuccessAfterDelay(() => { this.embeddingSuccess = null; });
        this.loadEmbeddingStatus();
      },
      error: (err) => {
        this.embeddingError = this.extractError(err, 'Embedding creation failed.');
        this.embeddingLoading = false;
      },
    });
  }

  // -------------------------------------------------------------------------
  // Template helpers
  // -------------------------------------------------------------------------

  formatSize(bytes: number): string {
    if (bytes < 0) return 'unknown';
    if (bytes < 1024) return `${bytes} B`;
    return `${(bytes / 1024).toFixed(1)} KB`;
  }

  formatDate(isoString: string): string {
    if (!isoString || isoString === 'unknown') return 'unknown';
    try {
      return new Date(isoString).toLocaleString();
    } catch {
      return isoString;
    }
  }

  // -------------------------------------------------------------------------
  // Private helpers
  // -------------------------------------------------------------------------

  private extractError(err: unknown, fallback: string): string {
    if (err && typeof err === 'object' && 'error' in err) {
      const body = (err as { error?: { error?: string } }).error;
      if (body?.error) {
        return body.error;
      }
    }
    return fallback;
  }

  private clearSuccessAfterDelay(clear: () => void): void {
    setTimeout(clear, 4000);
  }
}
