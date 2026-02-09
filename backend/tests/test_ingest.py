from datetime import datetime

import numpy as np

from app.ingest import DocumentIngestor
from app.schemas import DocumentRecord


class DummyEmbeddingService:
    def __init__(self, dim: int = 4):
        self.dim = dim

    def embed(self, texts):
        return np.tile(np.ones((1, self.dim), dtype="float32"), (len(texts), 1))


def _build_record(tmp_path):
    return DocumentRecord(
        id="doc-id",
        title="Sample",
        owner="tester",
        doc_type="text",
        collection="tests",
        tags=[],
        metadata={},
        file_path=str(tmp_path),
        text_summary="",
        created_at=datetime.utcnow(),
        updated_at=datetime.utcnow(),
    )


def test_chunk_text_block_respects_overlap(tmp_path):
    record = _build_record(tmp_path)
    ingestor = DocumentIngestor(DummyEmbeddingService(), chunk_size=10, chunk_overlap=5)
    text = " ".join(f"word{i}" for i in range(30))
    chunks = ingestor._chunk_text_block(record, page=1, text=text)
    assert len(chunks) > 1
    assert chunks[0].offset == 0
    assert chunks[1].offset == 5
    assert chunks[0].text != chunks[1].text
    assert chunks[0].metadata["doc_type"] == "text"


def test_ingestor_handles_empty_text(tmp_path):
    record = _build_record(tmp_path)
    ingestor = DocumentIngestor(DummyEmbeddingService())
    result = ingestor._build_chunks(record, [(None, "")])
    assert result == []
