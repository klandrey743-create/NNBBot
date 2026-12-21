package com.nbbot

/**
 * Read-only heuristic index for likely game data containers and map-related files.
 * This classifier never inspects file bytes; labels are discovery hints, not proof
 * that a file contains a level or navigation graph.
 */
object GameAssetCandidateClassifier {
    data class Candidate(
        val category: String,
        val reason: String,
        val mapRelatedName: Boolean
    )

    private val unityExtensions = setOf("assets", "bundle", "assetbundle", "unity3d", "resource", "ress")
    private val unrealExtensions = setOf("pak", "ucas", "utoc", "uasset", "umap")
    private val archiveExtensions = setOf("obb", "zip", "7z", "rar")
    private val databaseExtensions = setOf("db", "sqlite", "sqlite3")
    private val structuredExtensions = setOf("json", "xml", "yaml", "yml", "csv", "bytes")
    private val binaryExtensions = setOf("dat", "bin", "blob", "bank", "wem")

    private val mapNamePattern = Regex(
        """(^|[^a-z0-9])(map|maps|level|levels|dungeon|room|rooms|floor|floors|stage|scene|scenes|world|maze|tile|tiles|grid|navmesh|navigation)([^a-z0-9]|$)"""
    )

    fun classify(path: String, extension: String?): Candidate? {
        val ext = extension?.trim()?.lowercase()?.removePrefix(".").orEmpty()
        val mapRelated = mapNamePattern.containsMatchIn(path.lowercase())
        val category = when (ext) {
            in unityExtensions -> "UNITY_ASSET_CONTAINER"
            in unrealExtensions -> "UNREAL_ASSET_CONTAINER"
            in archiveExtensions -> "ARCHIVE_CONTAINER"
            in databaseExtensions -> "DATABASE"
            in structuredExtensions -> "STRUCTURED_DATA"
            in binaryExtensions -> "BINARY_RESOURCE"
            else -> null
        }
        if (category == null && !mapRelated) return null
        val reason = when {
            category != null && mapRelated -> "RESOURCE_EXTENSION_AND_MAP_RELATED_PATH"
            category != null -> "RESOURCE_LIKE_EXTENSION"
            else -> "MAP_RELATED_PATH_NAME"
        }
        return Candidate(category ?: "MAP_NAMED_FILE", reason, mapRelated)
    }
}
