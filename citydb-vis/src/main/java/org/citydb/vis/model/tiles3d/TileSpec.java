/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.model.tiles3d;

import org.citydb.vis.scene.BoundingVolume;

import java.util.List;

/**
 * Version-neutral description of one tile of a tileset file. It states the
 * facts a tileset has to convey and none of their encodings, so that every
 * 3D Tiles version can be written from the same description without knowing
 * about any other version:
 * <ul>
 *   <li>{@code bounds} is the scene bounding volume (degrees for X/Y, meters
 *       for Z), not a {@code region} array or a shape; {@code null} for a
 *       node without bounds.</li>
 *   <li>{@code content} names what the tile references by its position in the
 *       tile path scheme, not by a URI; {@code null} for a tile without
 *       content.</li>
 *   <li>{@code anchor} is the geodetic position {@code [longitude°,
 *       latitude°, height m]} the tile's content is encoded relative to, not
 *       a transformation matrix; {@code null} for a tile that adds no
 *       placement of its own. It is set on cell roots only, and all content
 *       below a cell root inherits its placement.</li>
 *   <li>{@code geometricError} is the unadjusted value in meters.</li>
 * </ul>
 * Refinement is not part of the description: every tile is refined by
 * replacement.
 * <p>
 * A tile that references a sub-tileset stands for the root of that file and
 * therefore has neither an anchor nor children here; both belong to the
 * description of the referenced file.
 */
public record TileSpec(BoundingVolume bounds, double geometricError, TileContentRef content,
                       double[] anchor, List<TileSpec> children) {

    /**
     * Whether this tile references another tileset file rather than
     * renderable content.
     */
    public boolean isSubTilesetRef() {
        return content != null && content.kind() == TileContentRef.Kind.SUB_TILESET;
    }
}
