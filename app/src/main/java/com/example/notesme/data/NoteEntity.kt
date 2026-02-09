package com.example.notesme.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val category: String,
    val folder: String,
    val isArchived: Boolean,
    val isStarred: Boolean,
    val isPinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)
