import json
from unittest.mock import patch

import numpy as np

from app.vector import VectorSearcher


class DummyEmbeddingService:
    def embed(self, texts):
        return np.array([[1.0, 0.0]], dtype="float32")


def _fake_rows():
    primary = np.array([1.0, 0.0], dtype="float32").tobytes()
    secondary = np.array([0.0, 1.0], dtype="float32").tobytes()
    return [
        {
            "chunk_id": "chunk-a",
            "document_id": "doc-a",
            "text": "alpha text",
            "page": 1,
            "offset": 0,
            "chunk_metadata": json.dumps({}),
            "embedding": primary,
            "title": "Doc A",
            "collection": "notes",
            "doc_type": "pdf",
        },
        {
            "chunk_id": "chunk-b",
            "document_id": "doc-b",
            "text": "beta text",
            "page": 2,
            "offset": 5,
            "chunk_metadata": json.dumps({}),
            "embedding": secondary,
            "title": "Doc B",
            "collection": "notes",
            "doc_type": "pdf",
        },
    ]


def test_vector_search_prioritizes_relevant_rows():
    searcher = VectorSearcher(DummyEmbeddingService())
    with patch("app.vector.search_chunks", return_value=_fake_rows()):
        results = searcher.search("query")
    assert results
    assert results[0].id == "chunk-a"
