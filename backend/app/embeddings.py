from __future__ import annotations

from typing import Iterable

import numpy as np


class EmbeddingService:
    def __init__(self, model_name: str = "all-MiniLM-L6-v2") -> None:
        from sentence_transformers import SentenceTransformer

        self._model = SentenceTransformer(model_name)

    def embed(self, texts: Iterable[str]) -> np.ndarray:
        sanitized = [text for text in texts if text is not None]
        if not sanitized:
            return np.empty(
                (0, self._model.get_sentence_embedding_dimension()), dtype="float32"
            )
        embeddings = self._model.encode(
            sanitized,
            convert_to_numpy=True,
            normalize_embeddings=True,
            show_progress_bar=False,
        )
        return embeddings.astype("float32")
