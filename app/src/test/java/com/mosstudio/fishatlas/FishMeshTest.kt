package com.mosstudio.fishatlas

import com.mosstudio.fishatlas.data.FishCatalog
import com.mosstudio.fishatlas.render.buildFishMesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FishMeshTest {
    @Test
    fun everySpeciesBuildsWithOutwardNormals() {
        assertEquals(19, FishCatalog.all.size)
        assertEquals(FishCatalog.all.size, FishCatalog.all.map { it.id }.distinct().size)
        for (fish in FishCatalog.all) {
            val mesh = buildFishMesh(fish)
            val count = mesh.vertices.size / 9
            assertTrue(fish.id, count > 200)
            assertEquals(fish.id, 0, mesh.bodyIndices.size % 3)
            assertEquals(fish.id, 0, mesh.finIndices.size % 3)
            assertTrue(fish.id, mesh.finIndices.isNotEmpty())
            for (index in mesh.bodyIndices) assertTrue(fish.id, index in 0 until count)
            for (index in mesh.finIndices) assertTrue(fish.id, index in 0 until count)
            assertFalse(fish.id, mesh.vertices.any { it.isNaN() })
            if (fish.shape.flat) {
                assertTrue(fish.id, extremeNormal(mesh, axis = 1, high = true) > 0.2f)
            } else {
                val positiveZ = extremeNormal(mesh, axis = 2, high = true)
                val negativeZ = extremeNormal(mesh, axis = 2, high = false)
                assertTrue("${fish.id} +Z $positiveZ", positiveZ > 0.2f)
                assertTrue("${fish.id} -Z $negativeZ", negativeZ < -0.2f)
            }
        }
    }

    private fun extremeNormal(mesh: com.mosstudio.fishatlas.render.FishMesh, axis: Int, high: Boolean): Float {
        var bestPosition = if (high) Float.NEGATIVE_INFINITY else Float.POSITIVE_INFINITY
        var bestNormal = 0f
        var offset = 0
        while (offset < mesh.vertices.size) {
            if (mesh.vertices[offset + 8] < 0.5f) {
                val position = mesh.vertices[offset + axis]
                val normal = mesh.vertices[offset + 3 + axis]
                val better = if (high) position > bestPosition else position < bestPosition
                if (better) {
                    bestPosition = position
                    bestNormal = normal
                }
            }
            offset += 9
        }
        return bestNormal
    }
}
