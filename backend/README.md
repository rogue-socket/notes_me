# Backend (FastAPI + Retrieval-RAG)

## Environment

The backend is implemented in FastAPI and expects to run inside the `notes_me_env1` conda environment (Python 3.11).

Activate it before running any commands:

```bash
conda activate notes_me_env1
```

### Required variables

- `GOOGLE_API_KEY` — mandatory for `/chat`. The app will emit a warning on startup if the key is missing.
- `GEMINI_MODEL` — optional override for the Gemini model, defaults to `gemini-1.5-pro`.

## Install

Install `uv`, then install all Python requirements:

```bash
python -m pip install uv
uv pip install -r /Users/yashagrawal/Documents/android_proj/notes_1/notes_me/backend/requirements.txt
```

## Data pipeline

- Raw uploads are written to `backend/data/uploads/<doc_type>/<doc_id>/...`. Every upload stores metadata in `backend/data/metadata.db`, including tags, owner, collection, and text summaries.
- A background ingestion worker (started via `FastAPI` startup) monitors the metadata table, re-chunks text/ocr output into 200-token windows with overlap, and persists dense embeddings to the same SQLite database.
- OCR is applied to PDFs and supported image formats via `PyPDF2` and `pytesseract`; fallback text readers cover `.txt`, `.md`, `.csv`, and others.
- A lightweight vector searcher returns the most relevant chunks for `/chat`, so responses can cite the uploaded notes.

## Run

```bash
uvicorn app.main:app --reload --app-dir /Users/yashagrawal/Documents/android_proj/notes_1/notes_me/backend
```

The server exposes both document-management endpoints and the RAG-enabled chat endpoint.

## Response behavior

- Chat uses a fixed system prompt so the model always declares whether a reply comes from app-specific documents or general LLM knowledge.
- Before replying the graph searches the vector store; if it finds relevant chunks, they are embedded into the prompt and cited by number. If nothing is found, a “no context” prompt path instructs the model to rely on its own knowledge and the response source becomes `llm`.
- Every `/chat` response now contains a `source` flag plus optional `citations` so clients can show “Document-backed answer” vs “LLM general knowledge”.

## Shutdown

- Press `Ctrl+C` in the terminal running `uvicorn` to stop the server; the shutdown handler cancels the ingest worker and flushes outstanding logs.
- If you must terminate from another shell, send `SIGINT`/`SIGTERM` (`kill -INT <pid>`), then wait for the “Backend shutdown complete” log before restarting.

## API

### Health

- `GET /health` — quick readiness check.

### Documents

- `POST /documents` — multipart upload (`file`) plus metadata (`title`, `owner`, `doc_type`, `collection`, `tags`, `metadata`). Tags can be JSON or comma-separated. Returns a summary of indexed chunks.
- `GET /documents` — list documents with optional query filters (`collection`, `doc_type`, `tags`).
- `GET /documents/{document_id}` — fetch a single document record, including metadata and summary.
- `POST /documents/{document_id}/reindex` — force re-ingestion of the file and update its chunks.

### History

- `GET /history/{conversation_id}` — replay stored messages for a conversation.

### Chat

- `POST /chat` — accepts `{ "conversation_id": "...", "message": "...", "filters": { ... } }`. Filters allow scoping retrieval by `collection`, `doc_type`, or `tags`. The response now includes `citations` extracted from the retrieved chunks.

## Testing

Run `pytest backend/tests` to verify the ingestion helpers and vector search behavior. The test suite uses dummy embedding services so it does not call Gemini.

## Logging & troubleshooting

- All backend events log through `notes_me.backend`; set `LOG_LEVEL` or `logging.basicConfig` if you need more/less verbosity.
- The startup path now unregisters the multiprocessing resource tracker for `shared_memory` and `semaphore`, which prevents the `resource_tracker: leaked semaphore objects` warning when SentenceTransformers loads model weights.
