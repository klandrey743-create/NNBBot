package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameAssetCandidateClassifierTest {
    @Test
    fun identifiesUnityAssetContainers() {
        assertEquals("UNITY_ASSET_CONTAINER",
            GameAssetCandidateClassifier.classify("Data/sharedassets0.assets", "assets")?.category)
        assertEquals("UNITY_ASSET_CONTAINER",
            GameAssetCandidateClassifier.classify("StreamingAssets/level.bundle", "bundle")?.category)
    }

    @Test
    fun identifiesUnrealContainersAndDatabases() {
        assertEquals("UNREAL_ASSET_CONTAINER",
            GameAssetCandidateClassifier.classify("Content/paks/game.pak", "pak")?.category)
        assertEquals("DATABASE",
            GameAssetCandidateClassifier.classify("data/world.sqlite", "sqlite")?.category)
    }

    @Test
    fun detectsMapRelatedNamesWithoutAssumingFileContents() {
        val result = GameAssetCandidateClassifier.classify("Data/Dungeons/level_03/config.json", "json")
        assertTrue(result?.mapRelatedName == true)
        assertEquals("RESOURCE_EXTENSION_AND_MAP_RELATED_PATH", result?.reason)
    }

    @Test
    fun doesNotTreatBitmapAsMapName() {
        assertNull(GameAssetCandidateClassifier.classify("Textures/bitmap_cache.tmp", "tmp"))
    }

    @Test
    fun preservesMapNamedUnknownExtensionAsCandidate() {
        assertEquals("MAP_NAMED_FILE",
            GameAssetCandidateClassifier.classify("World/Rooms/room_12.custom", "custom")?.category)
    }
}
