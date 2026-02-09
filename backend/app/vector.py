from __future__ import annotations

import json
from typing import List, Optional

import numpy as np

from app.embeddings import EmbeddingService
from app.schemas import DocumentChunk, RetrievalFilters
from app.storage import search_chunks


class VectorSearcher:
    def __init__(self, embedding_service: EmbeddingService) -> None:
        self.embedding_service = embedding_service

    def search(
        self,
        question: str,
        filters: Optional[RetrievalFilters] = None,
        top_k: int = 5,
    ) -> List[DocumentChunk]:
        filters = filters or RetrievalFilters()
        embeddings = self.embedding_service.embed([question])
        if embeddings.size == 0:
            return []
        query_vector = embeddings[0]
        rows = search_chunks(filters)
        results: List[tuple[float, DocumentChunk]] = []
        for row in rows:
            blob = row["embedding"]
            if not blob:
                continue
            candidate_vector = np.frombuffer(blob, dtype="float32")
            if candidate_vector.shape != query_vector.shape:
                continue
            score = float(np.dot(query_vector, candidate_vector))
            metadata = json.loads(row["chunk_metadata"] or "{}")
            metadata.update(
                {
                    "doc_title": row["title"] or "",
                    "collection": row["collection"] or "",
                    "doc_type": row["doc_type"] or "",
                }
            )
            chunk = DocumentChunk(
                id=row["chunk_id"],
                document_id=row["document_id"],
                text=row["text"],
                page=row["page"],
                offset=row["offset"],
                metadata=metadata,
            )
            results.append((score, chunk))
        results.sort(key=lambda item: item[0], reverse=True)
        return [chunk for _, chunk in results[:top_k]]
