from __future__ import annotations

import logging
import uuid
from pathlib import Path
from typing import Iterable, List, Optional, Tuple

from PIL import Image, UnidentifiedImageError
from PyPDF2 import PdfReader
import pytesseract

from app.embeddings import EmbeddingService
from app.schemas import DocumentChunk, DocumentRecord
from app.storage import (
    mark_document_indexing,
    store_chunks,
    update_document_summary,
    upsert_ingestion_status,
)

logger = logging.getLogger(__name__)


DEFAULT_CHUNK_SIZE = 200
DEFAULT_OVERLAP = 50


class DocumentIngestor:
    def __init__(
        self,
        embedding_service: EmbeddingService,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
        chunk_overlap: int = DEFAULT_OVERLAP,
    ) -> None:
        self.embedding_service = embedding_service
        self.chunk_size = max(1, chunk_size)
        self.chunk_overlap = min(self.chunk_size - 1, max(0, chunk_overlap))

    def ingest_document(self, record: DocumentRecord) -> int:
        file_path = Path(record.file_path)
        upsert_ingestion_status(
            record.id,
            record.title,
            record.doc_type,
            "processing",
            None,
        )
        if not file_path.exists():
            logger.warning("Document file missing: %s", file_path)
            mark_document_indexing(record.id, needs_indexing=True)
            upsert_ingestion_status(
                record.id,
                record.title,
                record.doc_type,
                "failed",
                "file missing",
            )
            return 0

        text_blocks = self._extract_text(file_path)
        combined_text = "\n\n".join(text for _, text in text_blocks if text).strip()
        if not combined_text:
            logger.debug("No text extracted for %s", record.id)
            update_document_summary(record.id, "")
            mark_document_indexing(record.id, needs_indexing=False)
            upsert_ingestion_status(
                record.id,
                record.title,
                record.doc_type,
                "ready",
                "no text extracted",
            )
            return 0

        chunks = self._build_chunks(record, text_blocks)
        if not chunks:
            update_document_summary(record.id, combined_text[:250])
            mark_document_indexing(record.id, needs_indexing=False)
            upsert_ingestion_status(
                record.id,
                record.title,
                record.doc_type,
                "ready",
                "no chunks generated",
            )
            return 0

        embeddings = self.embedding_service.embed([chunk.text for chunk in chunks])
        store_chunks(record.id, chunks, embeddings)
        update_document_summary(record.id, combined_text[:250])
        mark_document_indexing(record.id, needs_indexing=False)
        upsert_ingestion_status(
            record.id,
            record.title,
            record.doc_type,
            "ready",
            f"indexed {len(chunks)} chunks",
        )
        return len(chunks)

    def _extract_text(
        self, file_path: Path
    ) -> List[Tuple[Optional[int], str]]:
        suffix = file_path.suffix.lower()
        if suffix == ".pdf":
            return self._extract_pdf(file_path)
        if suffix in {".txt", ".md", ".csv", ".json"}:
            return [(None, file_path.read_text(errors="ignore"))]
        if suffix in {".png", ".jpg", ".jpeg", ".tiff", ".tif", ".bmp"}:
            return [(None, self._extract_image(file_path))]
        return [(None, self._extract_text_fallback(file_path))]

    def _extract_pdf(self, file_path: Path) -> List[Tuple[Optional[int], str]]:
        pages: List[Tuple[Optional[int], str]] = []
        try:
            reader = PdfReader(str(file_path))
            for idx, page in enumerate(reader.pages):
                text = page.extract_text() or ""
                if text.strip():
                    pages.append((idx + 1, text.strip()))
        except Exception as exc:
            logger.exception("Error reading PDF %s: %s", file_path, exc)
        return pages

    def _extract_image(self, file_path: Path) -> str:
        try:
            with Image.open(file_path) as image:
                return pytesseract.image_to_string(image).strip()
        except (UnidentifiedImageError, RuntimeError, pytesseract.TesseractError) as exc:
            logger.exception("OCR failed for %s: %s", file_path, exc)
            return ""

    def _extract_text_fallback(self, file_path: Path) -> str:
        try:
            return Path(file_path).read_text(errors="ignore").strip()
        except Exception as exc:
            logger.exception("Failed to read %s as text: %s", file_path, exc)
            return ""

    def _build_chunks(
        self,
        record: DocumentRecord,
        text_blocks: Iterable[Tuple[Optional[int], str]],
    ) -> List[DocumentChunk]:
        chunks: List[DocumentChunk] = []
        for page, text in text_blocks:
            if not text:
                continue
            chunks.extend(self._chunk_text_block(record, page, text))
        return chunks

    def _chunk_text_block(
        self,
        record: DocumentRecord,
        page: Optional[int],
        text: str,
    ) -> List[DocumentChunk]:
        tokens = text.split()
        if not tokens:
            return []
        step = max(1, self.chunk_size - self.chunk_overlap)
        idx = 0
        created_chunks: List[DocumentChunk] = []
        while idx < len(tokens):
            window = tokens[idx : idx + self.chunk_size]
            chunk_text = " ".join(window)
            metadata = {
                "title": record.title,
                "doc_type": record.doc_type,
                "collection": record.collection or "",
                "page": str(page) if page else "",
            }
            created_chunks.append(
                DocumentChunk(
                    id=str(uuid.uuid4()),
                    document_id=record.id,
                    text=chunk_text,
                    page=page,
                    offset=idx,
                    metadata=metadata,
                )
            )
            idx += step
        return created_chunks
