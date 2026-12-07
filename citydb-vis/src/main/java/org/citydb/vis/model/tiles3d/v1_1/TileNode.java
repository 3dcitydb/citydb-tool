/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.model.tiles3d.v1_1;

import org.citydb.vis.model.tiles3d.TileSpec;

import java.util.ArrayList;
import java.util.List;

/**
 * A tile node in the 3D Tiles 1.1 tileset hierarchy. Optional properties are
 * left null and omitted from the output by the JSON mapper's null-skipping —
 * this keeps tileset JSON compliant with the 3D Tiles spec (which treats
 * unspecified fields as absent, not as JSON {@code null}) and avoids
 * emitting {@code "content":null} / {@code "children":null} /
 * {@code "transform":null} clutter on every tile.
 */
public class TileNode {
    private static final String REFINE_REPLACE = "REPLACE";

    private TileBoundingVolume boundingVolume;
    private double geometricError;
    private String refine;
    private TileContent content;
    private double[] transform;
    private List<TileNode> children;

    /**
     * Build a tile node from a tile description with an optional content URI
     * (null for nodes without their own geometry).
     * <p>
     * Refinement is {@code REPLACE} for every tile: children take over from
     * the parent once their content meets the screen-space error. LOD-preview
     * cell roots need this so the low-resolution preview is hidden when the
     * high-resolution split leaves load; content-less intermediates
     * (aggregation, mixed-split, split depth>1) also use REPLACE so the
     * runtime never renders them alongside their descendants.
     */
    public static TileNode of(TileSpec spec, String contentUri) {
        TileNode tile = new TileNode();
        tile.boundingVolume = TileBoundingVolume.fromBoundingVolume(spec.bounds());
        tile.geometricError = spec.geometricError();
        tile.refine = REFINE_REPLACE;

        if (contentUri != null) {
            tile.content = new TileContent(contentUri);
        }

        if (!spec.children().isEmpty()) {
            tile.children = new ArrayList<>(spec.children().size());
        }

        return tile;
    }

    /**
     * Create a tile node that references an external subtileset. Always
     * emits {@code refine=REPLACE} so the parent tileset's view of this
     * tile matches the external subtree's intent regardless of how the
     * runtime resolves external-ref refinement (some implementations use
     * the external-ref tile's refine, others use the loaded subtree
     * root's refine — setting it explicitly here keeps both code paths
     * consistent).
     */
    public static TileNode ofExternalRef(TileSpec spec, String uri) {
        TileNode tile = new TileNode();
        tile.boundingVolume = TileBoundingVolume.fromBoundingVolume(spec.bounds());
        tile.geometricError = spec.geometricError();
        tile.content = new TileContent(uri);
        tile.refine = REFINE_REPLACE;
        return tile;
    }

    /**
     * Create a root tile with {@code refine=REPLACE}, an optional transform
     * ({@code null} for identity) and an empty child list.
     */
    static TileNode ofRoot(TileBoundingVolume boundingVolume, double geometricError,
                           double[] transform) {
        TileNode tile = new TileNode();
        tile.boundingVolume = boundingVolume;
        tile.geometricError = geometricError;
        tile.refine = REFINE_REPLACE;
        tile.transform = transform;
        tile.children = new ArrayList<>();
        return tile;
    }

    /**
     * Create a content-only tile (no children, no refine).
     */
    static TileNode ofContent(TileBoundingVolume boundingVolume, double geometricError,
                              String uri) {
        TileNode tile = new TileNode();
        tile.boundingVolume = boundingVolume;
        tile.geometricError = geometricError;
        tile.content = new TileContent(uri);
        return tile;
    }

    /**
     * Attach a per-cell ENU-to-ECEF transform to this tile. Set on cell-root
     * tiles so each cell is placed tangent to the WGS84 ellipsoid at its own
     * center; descendants inherit it via 3D Tiles' hierarchical transform
     * composition (their own transform stays absent = identity). The
     * geodetic {@code region} bounding volumes are unaffected by transforms,
     * so no bounding-volume recomputation is needed.
     */
    public TileNode setTransform(double[] transform) {
        this.transform = transform;
        return this;
    }

    public void addChild(TileNode child) {
        if (children == null) {
            children = new ArrayList<>();
        }
        children.add(child);
    }
}
