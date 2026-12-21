# Read-only game asset discovery

The folder inventory now adds an `assetDiscovery` section. It classifies files from SAF metadata only:

- Unity-like containers: `.assets`, `.bundle`, `.assetbundle`, `.unity3d`, `.resource`, `.ress`
- Unreal-like containers: `.pak`, `.ucas`, `.utoc`, `.uasset`, `.umap`
- Archives, databases, structured data and selected binary resource extensions
- Files whose paths contain map/level/dungeon/room/floor/scene/world/tile/grid/navigation terms

The report contains category counts, known aggregate sizes, a capped candidate list and map-name matches. It does not open file descriptors, read file contents, unpack archives, inspect process memory or capture network traffic. A candidate label is only a search hint: it does not prove that the file contains map geometry, a level definition or a navigation graph.

The inventory schema is version 2. The nested `assetDiscovery` object has its own schema version 1. Both `contentsRead` and `archiveContentsRead` are always false.
