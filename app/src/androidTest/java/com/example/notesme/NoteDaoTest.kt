package com.example.notesme

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.notesme.data.NoteEntity
import com.example.notesme.data.NotesDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoteDaoTest {
    private lateinit var db: NotesDatabase

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NotesDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun insertAndReadNote() = runBlocking {
        val note = NoteEntity(
            id = "1",
            title = "Title",
            content = "Body",
            category = "Work",
            folder = "Inbox",
            isArchived = false,
            isStarred = false,
            isPinned = false,
            createdAt = 1L,
            updatedAt = 1L
        )
        db.noteDao().upsert(note)
        val notes = db.noteDao().observeNotes().first()
        assertEquals(1, notes.size)
        assertEquals("Title", notes.first().title)
    }

    @Test
    fun updateNote() = runBlocking {
        val note = NoteEntity(
            id = "2",
            title = "Old",
            content = "Body",
            category = "General",
            folder = "Inbox",
            isArchived = false,
            isStarred = false,
            isPinned = false,
            createdAt = 1L,
            updatedAt = 1L
        )
        db.noteDao().upsert(note)
        db.noteDao().update(note.copy(title = "New", isStarred = true, isPinned = true, updatedAt = 2L))
        val notes = db.noteDao().observeNotes().first()
        assertEquals("New", notes.first().title)
        assertTrue(notes.first().isStarred)
        assertTrue(notes.first().isPinned)
    }

    @Test
    fun deleteNote() = runBlocking {
        val note = NoteEntity(
            id = "3",
            title = "Delete",
            content = "Body",
            category = "General",
            folder = "Inbox",
            isArchived = false,
            isStarred = false,
            isPinned = false,
            createdAt = 1L,
            updatedAt = 1L
        )
        db.noteDao().upsert(note)
        db.noteDao().delete(note)
        val notes = db.noteDao().observeNotes().first()
        assertTrue(notes.isEmpty())
    }

    @Test
    fun archiveAndMoveFolder() = runBlocking {
        val note = NoteEntity(
            id = "4",
            title = "Archive",
            content = "Body",
            category = "General",
            folder = "Inbox",
            isArchived = false,
            isStarred = false,
            isPinned = false,
            createdAt = 1L,
            updatedAt = 1L
        )
        db.noteDao().upsert(note)
        db.noteDao().update(note.copy(isArchived = true, folder = "Projects", updatedAt = 2L))
        val notes = db.noteDao().observeNotes().first()
        assertTrue(notes.first().isArchived)
        assertEquals("Projects", notes.first().folder)
    }
}
