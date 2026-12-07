/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.model.tiles3d.v1_1;

import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.tiles3d.MetadataSchema;

import java.util.List;

/**
 * 3D Tiles 1.1 tileset descriptor POJO, serialized to {@code tileset.json}
 * or sub-tileset JSON via Jackson.
 * <p>
 * The {@code schema} field is only set on the root tileset (via
 * {@link #ofRoot}); sub-tilesets leave it null, which the JSON mapper omits
 * from the output.
 */
public class TilesetDescriptor {
    private TilesetAsset asset;
    private MetadataSchema schema;
    private double geometricError;
    private TileNode root;

    /**
     * Create a root tileset descriptor with schema and a single external-ref
     * child pointing to the aggregation root's subtree file. The child sets
     * no refine of its own and inherits the root's {@code REPLACE}. The
     * emitter passes a {@code null} transform (identity): placement into
     * ECEF happens per cell, see {@code Tileset11Emitter}.
     */
    public static TilesetDescriptor ofRoot(double geometricError,
                                           TileBoundingVolume boundingVolume,
                                           double[] transform,
                                           List<AttrField> attrFields,
                                           TileBoundingVolume childBoundingVolume,
                                           double childGeometricError,
                                           String childUri) {
        TilesetDescriptor d = new TilesetDescriptor();
        d.asset = TilesetAsset.TILES_3D;
        d.schema = MetadataSchema.of(attrFields);
        d.geometricError = geometricError;

        TileNode rootTile = TileNode.ofRoot(boundingVolume, geometricError, transform);
        rootTile.addChild(TileNode.ofContent(
                childBoundingVolume, childGeometricError, childUri));

        d.root = rootTile;
        return d;
    }

    /**
     * Create a sub-tileset descriptor for an aggregation or per-cell subtree
     * split off from a parent tileset file.
     */
    public static TilesetDescriptor ofSubtileset(double geometricError,
                                                 TileNode rootTile) {
        TilesetDescriptor d = new TilesetDescriptor();
        d.asset = TilesetAsset.TILES_3D;
        d.geometricError = geometricError;
        d.root = rootTile;
        return d;
    }
}
