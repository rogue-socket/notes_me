package com.example.notesme

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.notesme.data.FolderEntity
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
class FolderDaoTest {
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
    fun createAndDeleteFolder() = runBlocking {
        val folder = FolderEntity(name = "Projects")
        db.folderDao().upsert(folder)
        val folders = db.folderDao().observeFolders().first()
        assertEquals(1, folders.size)
        db.folderDao().delete(folder)
        val afterDelete = db.folderDao().observeFolders().first()
        assertTrue(afterDelete.isEmpty())
    }
}
