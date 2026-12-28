package app.glint

import android.content.ContentUris
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glint.gallery.readPhotos
import app.glint.gallery.trash
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Deleting hides a photo and Undo brings back the same one. */
@RunWith(AndroidJUnit4::class)
class TrashTest {
    private val c = InstrumentationRegistry.getInstrumentation().targetContext
    private val all = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private fun trashed(): List<Uri> = c.contentResolver.query(all, arrayOf(MediaStore.MediaColumns._ID), Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }, null)!!
        .use { q -> buildList { while (q.moveToNext()) add(ContentUris.withAppendedId(all, q.getLong(0))) } }

    @Test fun trashAndUndo() {
        val one = readPhotos(c).first().uri
        assertEquals(listOf(one), trash(c, listOf(one), true))
        assertFalse(readPhotos(c).any { it.uri == one }); assertTrue(one in trashed())
        assertEquals(listOf(one), trash(c, listOf(one), false))
        assertTrue(readPhotos(c).any { it.uri == one }); assertFalse(one in trashed())
    }

    /** Run by hand to bring back everything Glint has in the trash. */
    @Test fun restoreAll() {
        if (InstrumentationRegistry.getArguments().getString("restore") != "yes") return
        val before = trashed(); trash(c, before, false); println("restored ${before.size}")
        assertEquals(0, trashed().size)
    }
}
