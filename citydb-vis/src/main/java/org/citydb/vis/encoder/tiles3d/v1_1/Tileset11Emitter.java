/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d.v1_1;

import org.citydb.vis.encoder.tiles3d.TilePaths;
import org.citydb.vis.encoder.tiles3d.TilesetEmitter;
import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.tiles3d.TileSpec;
import org.citydb.vis.model.tiles3d.v1_1.TileBoundingVolume;
import org.citydb.vis.model.tiles3d.v1_1.TileNode;
import org.citydb.vis.model.tiles3d.v1_1.TilesetDescriptor;
import org.citydb.vis.util.GeoTransform;
import org.citydb.vis.util.JsonHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Writes 3D Tiles 1.1 tileset JSON files: {@code tileset.json} as the entry
 * tileset and one {@code .json} file per subtree, via the
 * {@link TilesetDescriptor} POJOs.
 * <p>
 * Everything specific to 3D Tiles 1.1 is confined to this class and to the
 * {@code org.citydb.vis.model.tiles3d.v1_1} package: the file names, the
 * {@code region} bounding volumes, content URIs and the {@code transform}
 * matrix of a cell.
 * <p>
 * <b>Cell placement:</b> a cell root's anchor becomes a pure ENU-to-ECEF
 * {@code transform}. The GLB content is glTF Y-up; a 3D Tiles 1.1 runtime
 * rotates glTF content to Z-up before applying tile transforms, which is
 * what turns the Y-up content into the ENU frame this matrix expects.
 */
public class Tileset11Emitter implements TilesetEmitter {
    private static final String ENTRY_FILE = "tileset.json";
    private static final String SUBTREE_EXTENSION = ".json";

    @Override
    public String entryFileName() {
        return ENTRY_FILE;
    }

    /**
     * The entry tileset carries the metadata schema. Its root tile stays
     * identity (no transform); its single child references the aggregation
     * root's subtree file and sets no refine of its own, inheriting the
     * root's {@code REPLACE}.
     */
    @Override
    public void writeEntryTileset(Path outputDir, TileSpec root, List<AttrField> attrFields)
            throws IOException {
        TileSpec aggRef = root.children().get(0);
        String aggUri = TilePaths.SUBTREES_DIR + "/"
                + TilePaths.subtreeFile(aggRef.content().path(), SUBTREE_EXTENSION);

        TilesetDescriptor descriptor = TilesetDescriptor.ofRoot(
                root.geometricError(),
                TileBoundingVolume.fromBoundingVolume(root.bounds()),
                null, attrFields,
                TileBoundingVolume.fromBoundingVolume(aggRef.bounds()),
                aggRef.geometricError(), aggUri);

        JsonHelper.writePojo(outputDir.resolve(ENTRY_FILE), descriptor);
    }

    @Override
    public void writeSubTileset(Path subtreesDir, int[] rootPath, TileSpec root) throws IOException {
        // The subtree file lives at subtreesDir/<rootPath>.json; tile content
        // URIs must navigate up rootPath.length levels to reach the output
        // root, then back down into tiles/. Hoist the prefix here so
        // buildTileNode doesn't rebuild the same string for every mesh leaf.
        String tilePrefix = "../".repeat(rootPath.length) + TilePaths.TILES_DIR + "/";
        TileNode rootTile = buildTileNode(root, rootPath, tilePrefix);

        Path out = subtreesDir.resolve(TilePaths.subtreeFile(rootPath, SUBTREE_EXTENSION));
        Files.createDirectories(out.getParent());
        JsonHelper.writePojo(out, TilesetDescriptor.ofSubtileset(root.geometricError(), rootTile));
    }

    private static TileNode buildTileNode(TileSpec spec, int[] subtreeRootPath, String tilePrefix) {
        if (spec.isSubTilesetRef()) {
            // External ref: stays identity even for a cell root — the
            // transform is on the inline root of the referenced file.
            return TileNode.ofExternalRef(spec, TilePaths.relativeSubtreeUri(
                    subtreeRootPath, spec.content().path(), SUBTREE_EXTENSION));
        }

        String contentUri = spec.content() != null
                ? tilePrefix + TilePaths.tileFile(spec.content().path())
                : null;
        TileNode tile = TileNode.of(spec, contentUri);

        // Cell roots carry a per-cell ENU-to-ECEF transform anchored at their
        // own center; all cell content (this node plus every descendant) is
        // encoded relative to that anchor and inherits the transform.
        if (spec.anchor() != null) {
            tile.setTransform(GeoTransform.enuToEcefMatrix(spec.anchor()));
        }

        for (TileSpec child : spec.children()) {
            tile.addChild(buildTileNode(child, subtreeRootPath, tilePrefix));
        }

        return tile;
    }
}
