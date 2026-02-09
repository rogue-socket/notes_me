package com.example.notesme.data

import com.example.notesme.Document
import com.example.notesme.Note

fun NoteEntity.toNote(): Note {
    return Note(
        id = id,
        title = title,
        content = content,
        category = category,
        folder = folder,
        isArchived = isArchived,
        isStarred = isStarred,
        isPinned = isPinned,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

fun Note.toEntity(): NoteEntity {
    return NoteEntity(
        id = id,
        title = title,
        content = content,
        category = category,
        folder = folder,
        isArchived = isArchived,
        isStarred = isStarred,
        isPinned = isPinned,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

fun DocumentEntity.toDocument(): Document {
    return Document(
        id = id,
        displayName = displayName,
        uri = uri,
        createdAt = createdAt
    )
}

fun Document.toEntity(): DocumentEntity {
    return DocumentEntity(
        id = id,
        displayName = displayName,
        uri = uri,
        createdAt = createdAt
    )
}
