from __future__ import annotations

import json
import sqlite3
import threading
import uuid
from datetime import datetime
from pathlib import Path
from typing import Dict, Iterable, List, Optional

from app.schemas import (
    ConversationMessage,
    DocumentChunk,
    DocumentCreate,
    DocumentRecord,
    RetrievalFilters,
)

DATA_ROOT = Path(__file__).resolve().parent.parent / "data"
UPLOADS_DIR = DATA_ROOT / "uploads"
DB_PATH = DATA_ROOT / "metadata.db"

_DB_LOCK = threading.Lock()


def init_storage() -> None:
    DATA_ROOT.mkdir(parents=True, exist_ok=True)
    UPLOADS_DIR.mkdir(parents=True, exist_ok=True)
    with _connect() as conn:
        _ensure_tables(conn)


def _connect() -> sqlite3.Connection:
    conn = sqlite3.connect(DB_PATH, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def _ensure_tables(conn: sqlite3.Connection) -> None:
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS documents (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            owner TEXT NOT NULL,
            doc_type TEXT NOT NULL,
            collection TEXT,
            tags TEXT NOT NULL,
            metadata TEXT NOT NULL,
            file_path TEXT NOT NULL,
            text_summary TEXT,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL,
            needs_indexing INTEGER NOT NULL DEFAULT 1
        );

        CREATE TABLE IF NOT EXISTS chunks (
            id TEXT PRIMARY KEY,
            document_id TEXT NOT NULL,
            text TEXT NOT NULL,
            page INTEGER,
            offset INTEGER NOT NULL,
            metadata TEXT NOT NULL,
            embedding BLOB,
            FOREIGN KEY(document_id) REFERENCES documents(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS conversation_messages (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            conversation_id TEXT NOT NULL,
            role TEXT NOT NULL,
            content TEXT NOT NULL,
            created_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS ingestion_status (
            document_id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            doc_type TEXT NOT NULL,
            status TEXT NOT NULL,
            detail TEXT,
            updated_at TEXT NOT NULL
        );
        """
    )
    conn.commit()


def _now_iso() -> str:
    return datetime.utcnow().isoformat()


def _iso_to_epoch(iso_value: str) -> float:
    return datetime.fromisoformat(iso_value).timestamp()


def _row_to_document(row: sqlite3.Row) -> DocumentRecord:
    tags = json.loads(row["tags"] or "[]")
    metadata = json.loads(row["metadata"] or "{}")
    return DocumentRecord(
        id=row["id"],
        title=row["title"],
        owner=row["owner"],
        doc_type=row["doc_type"],
        collection=row["collection"],
        tags=tags,
        metadata=metadata,
        file_path=row["file_path"],
        text_summary=row["text_summary"],
        created_at=datetime.fromisoformat(row["created_at"]),
        updated_at=datetime.fromisoformat(row["updated_at"]),
    )


def add_document_record(
    create: DocumentCreate, file_path: Path, doc_id: Optional[str] = None
) -> DocumentRecord:
    doc_id = doc_id or str(uuid.uuid4())
    now = _now_iso()
    tags_json = json.dumps(create.tags or [])
    metadata_json = json.dumps(create.metadata or {})
    with _DB_LOCK, _connect() as conn:
        conn.execute(
            """
            INSERT INTO documents (
                id, title, owner, doc_type, collection, tags,
                metadata, file_path, text_summary, created_at, updated_at, needs_indexing
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)
            """,
            (
                doc_id,
                create.title,
                create.owner,
                create.doc_type,
                create.collection,
                tags_json,
                metadata_json,
                str(file_path),
                None,
                now,
                now,
            ),
        )
        conn.commit()
    return DocumentRecord(
        id=doc_id,
        title=create.title,
        owner=create.owner,
        doc_type=create.doc_type,
        collection=create.collection,
        tags=create.tags or [],
        metadata=create.metadata or {},
        file_path=str(file_path),
        text_summary=None,
        created_at=datetime.fromisoformat(now),
        updated_at=datetime.fromisoformat(now),
    )


def list_documents(filters: Optional[RetrievalFilters] = None) -> List[DocumentRecord]:
    filters = filters or RetrievalFilters()
    query = "SELECT * FROM documents WHERE 1=1"
    params: List[str] = []
    if filters.collection:
        query += " AND collection = ?"
        params.append(filters.collection)
    if filters.doc_type:
        query += " AND doc_type = ?"
        params.append(filters.doc_type)
    if filters.tags:
        for tag in filters.tags:
            query += " AND tags LIKE ?"
            params.append(f"%\"{tag}\"%")
    with _DB_LOCK, _connect() as conn:
        rows = conn.execute(query, params).fetchall()
    return [_row_to_document(row) for row in rows]


def get_document(doc_id: str) -> Optional[DocumentRecord]:
    with _DB_LOCK, _connect() as conn:
        row = conn.execute("SELECT * FROM documents WHERE id = ?", (doc_id,)).fetchone()
    if row is None:
        return None
    return _row_to_document(row)


def mark_document_indexing(doc_id: str, needs_indexing: bool = True) -> None:
    with _DB_LOCK, _connect() as conn:
        conn.execute(
            "UPDATE documents SET needs_indexing = ?, updated_at = ? WHERE id = ?",
            (1 if needs_indexing else 0, _now_iso(), doc_id),
        )
        conn.commit()


def update_document_summary(doc_id: str, summary: str) -> None:
    with _DB_LOCK, _connect() as conn:
        conn.execute(
            "UPDATE documents SET text_summary = ?, updated_at = ? WHERE id = ?",
            (summary, _now_iso(), doc_id),
        )
        conn.commit()


def get_pending_documents(limit: int = 5) -> List[DocumentRecord]:
    with _DB_LOCK, _connect() as conn:
        rows = conn.execute(
            "SELECT * FROM documents WHERE needs_indexing = 1 ORDER BY created_at ASC LIMIT ?",
            (limit,),
        ).fetchall()
    return [_row_to_document(row) for row in rows]


def clear_chunks(document_id: str) -> None:
    with _DB_LOCK, _connect() as conn:
        conn.execute("DELETE FROM chunks WHERE document_id = ?", (document_id,))
        conn.commit()


def store_chunks(document_id: str, chunks: List[DocumentChunk], embeddings) -> None:
    if len(chunks) != len(embeddings):
        raise ValueError("Chunks and embeddings counts must match.")
    clear_chunks(document_id)
    args: List[tuple] = []
    for chunk, vector in zip(chunks, embeddings):
        args.append(
            (
                chunk.id,
                document_id,
                chunk.text,
                chunk.page,
                chunk.offset,
                json.dumps(chunk.metadata),
                vector.astype("float32").tobytes(),
            )
        )
    with _DB_LOCK, _connect() as conn:
        conn.executemany(
            """
            INSERT INTO chunks (
                id, document_id, text, page, offset, metadata, embedding
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            args,
        )
        conn.commit()


def search_chunks(
    filters: Optional[RetrievalFilters] = None, limit: int = 500
) -> List[sqlite3.Row]:
    filters = filters or RetrievalFilters()
    query = """
        SELECT
            c.id AS chunk_id,
            c.document_id,
            c.text,
            c.page,
            c.offset,
            c.metadata AS chunk_metadata,
            c.embedding,
            d.title,
            d.collection,
            d.doc_type
        FROM chunks c
        JOIN documents d ON d.id = c.document_id
        WHERE 1=1
    """
    params: List[str] = []
    if filters.collection:
        query += " AND d.collection = ?"
        params.append(filters.collection)
    if filters.doc_type:
        query += " AND d.doc_type = ?"
        params.append(filters.doc_type)
    if filters.tags:
        for tag in filters.tags:
            query += " AND d.tags LIKE ?"
            params.append(f"%\"{tag}\"%")
    query += " ORDER BY d.updated_at DESC LIMIT ?"
    params.append(str(limit))
    with _DB_LOCK, _connect() as conn:
        rows = conn.execute(query, params).fetchall()
    return rows


def insert_conversation_message(
    conversation_id: str, role: str, content: str, created_at: Optional[str] = None
) -> None:
    timestamp = created_at or _now_iso()
    with _DB_LOCK, _connect() as conn:
        conn.execute(
            """
            INSERT INTO conversation_messages (
                conversation_id, role, content, created_at
            ) VALUES (?, ?, ?, ?)
            """,
            (conversation_id, role, content, timestamp),
        )
        conn.commit()


def load_conversation_history(
    conversation_id: str, limit: int = 50
) -> List[ConversationMessage]:
    with _DB_LOCK, _connect() as conn:
        rows = conn.execute(
            """
            SELECT role, content, created_at
            FROM conversation_messages
            WHERE conversation_id = ?
            ORDER BY created_at ASC
            LIMIT ?
            """,
            (conversation_id, limit),
        ).fetchall()
    history: List[ConversationMessage] = []
    for row in rows:
        history.append(
            ConversationMessage(
                role=row["role"],
                content=row["content"],
                created_at=datetime.fromisoformat(row["created_at"]),
            )
        )
    return history


def upsert_ingestion_status(
    document_id: str,
    title: str,
    doc_type: str,
    status: str,
    detail: Optional[str] = None,
) -> None:
    timestamp = _now_iso()
    with _DB_LOCK, _connect() as conn:
        conn.execute(
            """
            INSERT INTO ingestion_status (
                document_id, title, doc_type, status, detail, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(document_id) DO UPDATE SET
                title = excluded.title,
                doc_type = excluded.doc_type,
                status = excluded.status,
                detail = excluded.detail,
                updated_at = excluded.updated_at
            """,
            (document_id, title, doc_type, status, detail, timestamp),
        )
        conn.commit()


def list_ingestion_status(limit: int = 50) -> List[dict]:
    with _DB_LOCK, _connect() as conn:
        rows = conn.execute(
            """
            SELECT document_id, title, doc_type, status, detail, updated_at
            FROM ingestion_status
            ORDER BY updated_at DESC
            LIMIT ?
            """,
            (limit,),
        ).fetchall()
    results: List[dict] = []
    for row in rows:
        results.append(
            {
                "id": row["document_id"],
                "type": row["doc_type"],
                "status": row["status"],
                "detail": row["detail"],
                "updated_at": _iso_to_epoch(row["updated_at"]),
                "title": row["title"],
            }
        )
    return results
