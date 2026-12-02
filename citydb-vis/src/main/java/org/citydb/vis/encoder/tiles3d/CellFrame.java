/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d;

import org.citydb.vis.scene.BoundingVolume;
import org.citydb.vis.util.GeoTransform;

/**
 * Maps node-local welded positions to cell-centered ENU meters, the frame
 * that the cell root's per-cell ENU-to-ECEF tile transform maps into global
 * ECEF.
 * <p>
 * Welded positions of explicit geometry are relative to the node center as
 * EPSG:4326 degree offsets (X/Y) plus meters (Z). {@link #from} converts
 * them exactly: every vertex goes from geodetic coordinates to ECEF in
 * double precision, and the ECEF offset from the cell center is rotated onto
 * the cell's east/north/up axes. This is the exact inverse of the tile
 * transform, so a vertex ends up at its true position however far it is from
 * the cell center. Scaling the degree offsets by meters-per-degree factors
 * instead would treat the cell as flat and misplace a vertex by an amount
 * growing with the square of that distance (about 8 cm in height at 1 km,
 * 8 m at 10 km).
 * <p>
 * The {@link #identity}/{@link #scaled} prototype variants take positions
 * that are already local Cartesian meters.
 */
final class CellFrame {
    // Prototype frames: uniform scale, no geodetic conversion.
    private final double scale;

    // Geodetic frames: node center [lon, lat, height] the welded positions
    // are relative to, and the cell center in ECEF with its ENU basis. All
    // null for prototype frames.
    private final double[] nodeCenter;
    private final double[] cellCenterEcef;
    private final GeoTransform.EnuBasis cellBasis;

    private CellFrame(double scale, double[] nodeCenter, double[] cellCenterEcef,
                      GeoTransform.EnuBasis cellBasis) {
        this.scale = scale;
        this.nodeCenter = nodeCenter;
        this.cellCenterEcef = cellCenterEcef;
        this.cellBasis = cellBasis;
    }

    /**
     * Identity frame for instanced prototype meshes: their welded
     * positions are already local Cartesian meters centered on the
     * template origin, so no geodetic conversion and no cell offset apply —
     * placement happens per instance via the TRS attributes.
     */
    static CellFrame identity() {
        return scaled(1.0);
    }

    /**
     * Uniform-scale frame for instanced prototype meshes, used to bake the
     * prototype's normalization scale into the encoded vertex positions:
     * CesiumJS computes an instanced model's culling bounds from the
     * prototype's POSITION extents expanded by the instance TRANSLATION
     * range only — instance SCALE is ignored, so a scaled-up template
     * yields a bounding sphere too small by that factor and the model is
     * frustum-culled (or near-plane-clipped) when the camera comes close.
     * Encoding the prototype at world size (and dividing each instance's
     * SCALE accordingly) is placement-equivalent and keeps those bounds
     * correct.
     */
    static CellFrame scaled(double scale) {
        return new CellFrame(scale, null, null, null);
    }

    /**
     * Frame for explicit geometry welded relative to the center of
     * {@code mbs}, in the cell anchored at {@code cellCenter}
     * ([lon, lat, height]) — the same anchor the cell root's tile transform
     * is built from.
     */
    static CellFrame from(BoundingVolume mbs, double[] cellCenter) {
        return new CellFrame(1.0,
                new double[]{mbs.getCenterX(), mbs.getCenterY(), mbs.getCenterZ()},
                GeoTransform.geodeticToEcef(cellCenter[0], cellCenter[1], cellCenter[2]),
                GeoTransform.EnuBasis.at(cellCenter[0], cellCenter[1]));
    }

    /**
     * Convert one welded position to the frame's east/north/up meters,
     * written to {@code enu}.
     */
    void toEnu(float[] weldedPosition, double[] enu) {
        if (nodeCenter == null) {
            enu[0] = weldedPosition[0] * scale;
            enu[1] = weldedPosition[1] * scale;
            enu[2] = weldedPosition[2] * scale;
            return;
        }

        // The float offsets are widened before the node center is added, so
        // the sum keeps the full resolution of the offset.
        double[] ecef = GeoTransform.geodeticToEcef(
                nodeCenter[0] + (double) weldedPosition[0],
                nodeCenter[1] + (double) weldedPosition[1],
                nodeCenter[2] + (double) weldedPosition[2]);
        cellBasis.rotateEcefToEnu(
                ecef[0] - cellCenterEcef[0],
                ecef[1] - cellCenterEcef[1],
                ecef[2] - cellCenterEcef[2],
                enu);
    }
}
