from __future__ import annotations

from typing import List

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage
from langgraph.graph import StateGraph

from app.schemas import (
    ChatState,
    ConversationMessage,
    RetrievalFilters,
)
from app.storage import insert_conversation_message, load_conversation_history
from app.vector import VectorSearcher

SYSTEM_PROMPT = (
    "You are a retrieval-augmented assistant. Answer using ONLY the provided "
    "app context and cite the numbered snippets."
)


def build_chat_graph(llm, vector_searcher: VectorSearcher):
    graph = StateGraph(ChatState)

    def prepare_node(state: ChatState) -> ChatState:
        filters = state.filters or RetrievalFilters()
        state.filters = filters
        history = load_conversation_history(state.conversation_id)
        history.append(ConversationMessage(role="user", content=state.question))
        insert_conversation_message(state.conversation_id, "user", state.question)
        state.history = history
        return state

    def retrieve_node(state: ChatState) -> ChatState:
        state.retrieved_chunks = vector_searcher.search(
            state.question, state.filters, top_k=5
        )
        return state

    def prompt_builder_node(state: ChatState) -> ChatState:
        context_lines: List[str] = []
        for idx, chunk in enumerate(state.retrieved_chunks):
            source = chunk.metadata.get("doc_title") or chunk.document_id
            page_label = chunk.page or "N/A"
            snippet = " ".join(chunk.text.splitlines())[:400]
            context_lines.append(f"[{idx + 1}] {snippet} (source: {source} page {page_label})")
        history_text = "\n".join(f"{msg.role}: {msg.content}" for msg in state.history)
        context_payload = "\n".join(context_lines) or "No context available."
        if state.retrieved_chunks:
            state.used_context = True
            state.source = "context"
            state.prompt_text = (
                "Use the snippets below when formulating your reply, citing them by number.\n"
                f"Relevant snippets:\n{context_payload}\n"
                f"Conversation history:\n{history_text}\n"
                f"Question:\n{state.question}"
            )
        else:
            state.used_context = False
            state.source = "no_context"
            state.prompt_text = f"Question:\n{state.question}"
        return state

    def llm_node(state: ChatState) -> ChatState:
        if not state.retrieved_chunks:
            state.ai_response = (
                "I do not have any indexed notes or documents yet. "
                "Add notes or documents and try again."
            )
            state.source = "no_context"
            return state
        if not state.prompt_text:
            raise ValueError("Prompt text must be generated before calling the model.")
        system_message = SystemMessage(
            content=SYSTEM_PROMPT
        )
        human_message = HumanMessage(content=state.prompt_text)
        response = llm.invoke([system_message, human_message])
        content = (
            response.content
            if isinstance(response, AIMessage)
            else str(getattr(response, "content", ""))
        )
        state.ai_response = content
        return state

    def postprocess_node(state: ChatState) -> ChatState:
        if state.ai_response is None:
            raise ValueError("LLM failed to return a response.")
        insert_conversation_message(
            state.conversation_id, "assistant", state.ai_response
        )
        citations: List[str] = []
        for idx, chunk in enumerate(state.retrieved_chunks[:3]):
            source = chunk.metadata.get("doc_title") or chunk.document_id
            page_label = chunk.page or "N/A"
            citations.append(f"{idx + 1}. {source} (page {page_label})")
        state.citations = citations or ["No app context available."]
        if state.source is None:
            state.source = "context" if state.retrieved_chunks else "no_context"
        return state

    graph.add_node("prepare", prepare_node)
    graph.add_node("retrieve", retrieve_node)
    graph.add_node("prompt", prompt_builder_node)
    graph.add_node("model", llm_node)
    graph.add_node("postprocess", postprocess_node)

    graph.add_edge("prepare", "retrieve")
    graph.add_edge("retrieve", "prompt")
    graph.add_edge("prompt", "model")
    graph.add_edge("model", "postprocess")

    graph.set_entry_point("prepare")
    graph.set_finish_point("postprocess")
    return graph.compile()
