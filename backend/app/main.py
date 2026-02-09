from __future__ import annotations

import asyncio
import json
import logging
import os
import uuid
import warnings
from contextlib import suppress
from pathlib import Path
from typing import List, Optional

from dotenv import load_dotenv
from fastapi import FastAPI, File, Form, HTTPException, Query, UploadFile
from langchain_google_genai import ChatGoogleGenerativeAI

from app.embeddings import EmbeddingService
from app.graph import build_chat_graph
from app.ingest import DocumentIngestor
from app.schemas import (
    ChatRequest,
    ChatResponse,
    ChatState,
    ConversationHistory,
    DocumentCreate,
    DocumentDetailResponse,
    DocumentListResponse,
    DocumentUploadResponse,
    IngestStatus,
    NoteCreate,
    RetrievalFilters,
)
from app.storage import (
    UPLOADS_DIR,
    add_document_record,
    get_document,
    init_storage,
    list_ingestion_status,
    list_documents,
    mark_document_indexing,
    get_pending_documents,
    load_conversation_history,
    upsert_ingestion_status,
)
from app.vector import VectorSearcher

load_dotenv()

warnings.filterwarnings(
    "ignore",
    message=r"resource_tracker: There appear to be .* leaked semaphore objects to clean up at shutdown",
    category=UserWarning,
)

GOOGLE_API_KEY = os.getenv("GOOGLE_API_KEY", "").strip()
GEMINI_MODEL = os.getenv("GEMINI_MODEL", "gemini-1.5-pro")

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("notes_me.backend")

app = FastAPI(title="Notes Me API", version="0.3.0")

init_storage()

embedding_service = EmbeddingService()
document_ingestor = DocumentIngestor(embedding_service)
vector_searcher = VectorSearcher(embedding_service)

llm_instance = None
chat_graph = None
if GOOGLE_API_KEY:
    try:
        llm_instance = ChatGoogleGenerativeAI(
            model=GEMINI_MODEL,
            google_api_key=GOOGLE_API_KEY,
            temperature=0.2,
        )
        chat_graph = build_chat_graph(llm_instance, vector_searcher)
        logger.info("LLM graph initialized with model %s", GEMINI_MODEL)
    except Exception:
        logger.exception("Unable to configure LLM graph.")
else:
    logger.warning(
        "GOOGLE_API_KEY is not configured; /chat will be disabled until the key is provided."
    )

_ingest_task: Optional[asyncio.Task] = None
INGEST_INTERVAL_SECONDS = 5.0


def _parse_tags(raw: Optional[str]) -> List[str]:
    if not raw:
        return []
    raw = raw.strip()
    if raw.startswith("[") and raw.endswith("]"):
        try:
            parsed = json.loads(raw)
            if isinstance(parsed, list):
                return [str(item).strip() for item in parsed if str(item).strip()]
        except json.JSONDecodeError:
            pass
    return [segment.strip() for segment in raw.split(",") if segment.strip()]


def _parse_metadata(raw: Optional[str]) -> dict:
    if not raw:
        return {}
    try:
        data = json.loads(raw)
        if isinstance(data, dict):
            return {str(key): str(value) for key, value in data.items()}
    except json.JSONDecodeError:
        pass
    return {}


def _ensure_vector_filters(
    collection: Optional[str],
    doc_type: Optional[str],
    tags: Optional[str],
) -> Optional[RetrievalFilters]:
    tag_list = _parse_tags(tags)
    if not any((collection, doc_type, tag_list)):
        return None
    return RetrievalFilters(
        collection=collection,
        doc_type=doc_type,
        tags=tag_list or None,
    )


async def _ingest_worker() -> None:
    logger.info("Document ingest worker starting (interval %.1fs)", INGEST_INTERVAL_SECONDS)
    try:
        while True:
            pending = get_pending_documents()
            if pending:
                logger.debug("Ingest worker picked up %d pending documents", len(pending))
            for document in pending:
                try:
                    await asyncio.to_thread(document_ingestor.ingest_document, document)
                    logger.info("Indexed document %s (%s)", document.id, document.title)
                except Exception:
                    logger.exception("Failed to ingest document %s", document.id)
                    upsert_ingestion_status(
                        document.id,
                        document.title,
                        document.doc_type,
                        "failed",
                        "ingest worker error",
                    )
            await asyncio.sleep(INGEST_INTERVAL_SECONDS)
    except asyncio.CancelledError:
        logger.info("Document ingest worker stopped.")


@app.on_event("startup")
async def _startup_event() -> None:
    global _ingest_task
    if _ingest_task and not _ingest_task.done():
        return
    _ingest_task = asyncio.create_task(_ingest_worker())
    logger.info("Backend startup complete; ingest worker scheduled.")


@app.on_event("shutdown")
async def _shutdown_event() -> None:
    global _ingest_task
    if _ingest_task:
        _ingest_task.cancel()
        with suppress(asyncio.CancelledError):
            await _ingest_task
    logger.info("Backend shutdown complete; ingest worker cancelled.")


@app.get("/health")
def health() -> dict:
    return {"status": "ok"}


@app.post("/documents", response_model=DocumentUploadResponse)
async def upload_document(
    title: Optional[str] = Form(None),
    owner: Optional[str] = Form(None),
    doc_type: str = Form("document"),
    collection: Optional[str] = Form(None),
    tags: Optional[str] = Form(None),
    metadata: Optional[str] = Form(None),
    file: UploadFile = File(...),
) -> DocumentUploadResponse:
    logger.info("Uploading document %s (type=%s) by %s", title, doc_type, owner)
    tags_list = _parse_tags(tags)
    metadata_dict = _parse_metadata(metadata)
    if not metadata_dict and metadata:
        metadata_dict = {"raw": metadata}
    destination = UPLOADS_DIR / doc_type / str(uuid.uuid4())
    destination.mkdir(parents=True, exist_ok=True)
    filename = Path(file.filename or "").name or f"upload-{uuid.uuid4()}"
    file_path = destination / filename
    contents = await file.read()
    file_path.write_bytes(contents)
    effective_title = title or metadata_dict.get("raw") or filename
    effective_owner = owner or "local"
    document = add_document_record(
        DocumentCreate(
            title=effective_title,
            owner=effective_owner,
            doc_type=doc_type,
            collection=collection,
            tags=tags_list,
            metadata=metadata_dict,
        ),
        file_path,
    )
    upsert_ingestion_status(
        document.id,
        document.title,
        document.doc_type,
        "queued",
        "awaiting ingestion",
    )
    return DocumentUploadResponse(document=document, chunks_indexed=0)


@app.post("/notes", response_model=DocumentUploadResponse)
async def ingest_note(payload: NoteCreate) -> DocumentUploadResponse:
    title = payload.title.strip() or "Untitled"
    body = payload.body or ""
    doc_type = payload.doc_type or "note"
    collection = payload.collection or "notes"
    owner = payload.owner or "local"
    tags = payload.tags or []
    metadata = payload.metadata or {}

    destination = UPLOADS_DIR / doc_type / str(uuid.uuid4())
    destination.mkdir(parents=True, exist_ok=True)
    file_path = destination / "note.txt"
    file_path.write_text(body, encoding="utf-8")

    document = add_document_record(
        DocumentCreate(
            title=title,
            owner=owner,
            doc_type=doc_type,
            collection=collection,
            tags=tags,
            metadata=metadata,
        ),
        file_path,
    )
    upsert_ingestion_status(
        document.id,
        document.title,
        document.doc_type,
        "queued",
        "awaiting ingestion",
    )
    return DocumentUploadResponse(document=document, chunks_indexed=0)


@app.get("/documents", response_model=DocumentListResponse)
def list_all_documents(
    collection: Optional[str] = Query(None),
    doc_type: Optional[str] = Query(None),
    tags: Optional[str] = Query(None),
) -> DocumentListResponse:
    logger.info(
        "Listing documents (collection=%s, doc_type=%s, tags=%s)", collection, doc_type, tags
    )
    filters = _ensure_vector_filters(collection, doc_type, tags)
    documents = list_documents(filters)
    return DocumentListResponse(documents=documents)


@app.get("/ingest/status", response_model=List[IngestStatus])
def ingest_status() -> List[IngestStatus]:
    items = list_ingestion_status()
    return [IngestStatus(**item) for item in items]


@app.get("/documents/{document_id}", response_model=DocumentDetailResponse)
def document_detail(document_id: str) -> DocumentDetailResponse:
    logger.info("Fetching document detail %s", document_id)
    record = get_document(document_id)
    if record is None:
        raise HTTPException(status_code=404, detail="Document not found")
    return DocumentDetailResponse(**record.dict())


@app.post("/documents/{document_id}/reindex", response_model=DocumentUploadResponse)
async def reindex_document(document_id: str) -> DocumentUploadResponse:
    logger.info("Reindex request for document %s", document_id)
    record = get_document(document_id)
    if record is None:
        raise HTTPException(status_code=404, detail="Document not found")
    mark_document_indexing(document_id, True)
    upsert_ingestion_status(
        record.id,
        record.title,
        record.doc_type,
        "queued",
        "reindex requested",
    )
    return DocumentUploadResponse(document=record, chunks_indexed=0)


@app.get("/history/{conversation_id}", response_model=ConversationHistory)
def get_history(conversation_id: str) -> ConversationHistory:
    logger.info("Fetching history for conversation %s", conversation_id)
    messages = load_conversation_history(conversation_id)
    return ConversationHistory(conversation_id=conversation_id, messages=messages)


@app.post("/chat", response_model=ChatResponse)
def chat(request: ChatRequest) -> ChatResponse:
    if chat_graph is None:
        raise HTTPException(
            status_code=500, detail="LLM or graph is not configured. Set GOOGLE_API_KEY."
        )
    filters = request.filters or RetrievalFilters()
    logger.info(
        "Chat request %s filters=%s", request.conversation_id, filters.dict(exclude_none=True)
    )
    state = ChatState(
        conversation_id=request.conversation_id,
        question=request.message,
        filters=filters,
        history=[],
        retrieved_chunks=[],
    )
    result = chat_graph.invoke(state)
    chat_state = ChatState.model_validate(result)
    if not chat_state.ai_response:
        logger.error("Graph completed without producing an AI response: %s", chat_state.dict())
        raise HTTPException(status_code=500, detail="LLM failed to return a reply")
    logger.info("Chat response ready for %s", request.conversation_id)
    return ChatResponse(
        conversation_id=chat_state.conversation_id,
        reply=chat_state.ai_response,
        citations=chat_state.citations,
        source=chat_state.source or ("context" if chat_state.used_context else "llm"),
    )
