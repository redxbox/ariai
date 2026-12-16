package com.ariai.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageStoreGeneratedMediaTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun clearGeneratedKeepsFilesStillReferencedByMessages() {
        ImageStore.init(tempFolder.root)
        val referenced = ImageStore.saveAudio(byteArrayOf(1, 2, 3))
        val unreferenced = ImageStore.saveAudio(byteArrayOf(4, 5, 6, 7))

        assertEquals(referenced.length() + unreferenced.length(), ImageStore.generatedBytes())

        assertEquals(1, ImageStore.clearGenerated(setOf(referenced.absolutePath)))
        assertTrue(referenced.exists())
        assertFalse(unreferenced.exists())
    }

    @Test
    fun generatedBytesCountsOnlyFilesNotReferencedByMessages() {
        ImageStore.init(tempFolder.root)
        val referenced = ImageStore.saveAudio(byteArrayOf(1, 2, 3))
        val unreferenced = ImageStore.saveAudio(byteArrayOf(4, 5, 6, 7))

        assertEquals(unreferenced.length(), ImageStore.generatedBytes(setOf(referenced.absolutePath)))
    }
}
