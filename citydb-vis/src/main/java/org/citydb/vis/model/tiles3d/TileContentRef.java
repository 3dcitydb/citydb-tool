/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.model.tiles3d;

/**
 * Version-neutral reference from a tile to the file it loads. The target is
 * identified by its tile path (the position of the scene node in the
 * aggregation tree); turning that path into a file name and a relative URI
 * is left to the writer of the respective 3D Tiles version, because file
 * extensions differ between versions.
 */
public record TileContentRef(Kind kind, int[] path) {

    public enum Kind {
        /**
         * Renderable content: the binary glTF of a mesh node.
         */
        GLB,
        /**
         * Another tileset file holding the subtree below the tile.
         */
        SUB_TILESET
    }

    public static TileContentRef glb(int[] path) {
        return new TileContentRef(Kind.GLB, path);
    }

    public static TileContentRef subTileset(int[] path) {
        return new TileContentRef(Kind.SUB_TILESET, path);
    }
}
