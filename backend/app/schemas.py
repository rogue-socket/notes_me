from __future__ import annotations

from datetime import datetime
from typing import Dict, List, Optional

from pydantic import BaseModel, Field


class RetrievalFilters(BaseModel):
    collection: Optional[str] = None
    tags: Optional[List[str]] = None
    doc_type: Optional[str] = None


class DocumentCreate(BaseModel):
    title: str
    owner: str
    doc_type: str
    collection: Optional[str] = None
    tags: Optional[List[str]] = None
    metadata: Optional[Dict[str, str]] = None


class DocumentRecord(BaseModel):
    id: str
    title: str
    owner: str
    doc_type: str
    collection: Optional[str]
    tags: List[str]
    metadata: Dict[str, str]
    file_path: str
    text_summary: Optional[str]
    created_at: datetime
    updated_at: datetime


class DocumentListResponse(BaseModel):
    documents: List[DocumentRecord]


class DocumentDetailResponse(DocumentRecord):
    pass


class DocumentChunk(BaseModel):
    id: str
    document_id: str
    text: str
    page: Optional[int]
    offset: int
    metadata: Dict[str, str]


class DocumentUploadResponse(BaseModel):
    document: DocumentRecord
    chunks_indexed: int


class NoteCreate(BaseModel):
    title: str
    body: str
    doc_type: Optional[str] = "note"
    collection: Optional[str] = "notes"
    owner: Optional[str] = None
    tags: Optional[List[str]] = None
    metadata: Optional[Dict[str, str]] = None


class IngestStatus(BaseModel):
    id: str
    type: str
    status: str
    detail: Optional[str] = None
    updated_at: float
    title: Optional[str] = None


class ConversationMessage(BaseModel):
    role: str
    content: str
    created_at: datetime = Field(default_factory=datetime.utcnow)


class ConversationHistory(BaseModel):
    conversation_id: str
    messages: List[ConversationMessage]


class ChatRequest(BaseModel):
    conversation_id: str
    message: str
    filters: Optional[RetrievalFilters] = None


class ChatResponse(BaseModel):
    conversation_id: str
    reply: str
    citations: Optional[List[str]] = None
    source: str


class ChatState(BaseModel):
    conversation_id: str
    question: str
    filters: RetrievalFilters
    history: List[ConversationMessage]
    retrieved_chunks: List[DocumentChunk]
    prompt_text: Optional[str] = None
    ai_response: Optional[str] = None
    citations: Optional[List[str]] = None
    used_context: bool = False
    source: Optional[str] = None
    citations: Optional[List[str]] = None
