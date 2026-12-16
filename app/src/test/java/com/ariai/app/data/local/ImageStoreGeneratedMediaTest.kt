package com.ariai.app.data.local

import org.junit.Assert.assertEquals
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
        val keep = setOf(referenced.absolutePath)

        assertEquals(referenced.length() + unreferenced.length(), ImageStore.generatedBytes())

        assertEquals(1, ImageStore.clearGenerated(keep))
        assertTrue(referenced.exists())
        assertTrue(!unreferenced.exists())
    }

    @Test
    fun generatedBytesSkipsExcludedFiles() {
        ImageStore.init(tempFolder.root)
        val referenced = ImageStore.saveAudio(byteArrayOf(1, 2, 3))
        ImageStore.saveAudio(byteArrayOf(4, 5, 6, 7))

        assertEquals(referenced.length(), ImageStore.generatedBytes(setOf(referenced.absolutePath)))
    }
}
