/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d;

import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.tiles3d.TileSpec;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Writes tileset files in the layout of one 3D Tiles version from
 * version-neutral {@link TileSpec} descriptions.
 * <p>
 * Everything that differs between 3D Tiles versions belongs to an
 * implementation: file names and extensions, URIs, the encoding of bounding
 * volumes and of the placement of a cell, and any adjustment a version needs
 * on top of the neutral values. Implementations of different versions do not
 * depend on each other, and {@link TilesetSerializer}, which decides what
 * goes into which file, knows none of them.
 */
public interface TilesetEmitter {

    /**
     * Name of the entry tileset file, relative to the output directory.
     */
    String entryFileName();

    /**
     * Write the entry tileset into {@code outputDir}. {@code root} covers the
     * whole dataset and has exactly one child, a reference to the sub-tileset
     * of the aggregation root. {@code attrFields} are the per-feature
     * attribute columns of the dataset.
     */
    void writeEntryTileset(Path outputDir, TileSpec root, List<AttrField> attrFields) throws IOException;

    /**
     * Write the sub-tileset of the scene node at tile path {@code rootPath}
     * below {@code subtreesDir}. {@code root} describes that node; its
     * children are the node's direct children, each either a leaf or a
     * reference to a further sub-tileset.
     */
    void writeSubTileset(Path subtreesDir, int[] rootPath, TileSpec root) throws IOException;
}
