/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d;

import org.citydb.vis.util.GeoTransform;

/**
 * Converts an instance's placement payload — anchor (EPSG:4326), rotation
 * quaternion (prototype-local → ENU at the anchor), per-axis scale — into the
 * TRS attribute rows of glTF {@code EXT_mesh_gpu_instancing} in the node's
 * cell-local Y-up frame.
 * <p>
 * With {@code R} the payload rotation, {@code S} the payload scale,
 * {@code B_A} / {@code B_C} the ENU bases (columns east, north, up in ECEF)
 * at the instance anchor and at the cell anchor, and {@code P} the ENU→glTF
 * axis map (x=east, y=up, z=−north; a proper rotation, det +1):
 * <pre>
 *   translation = P · B_Cᵀ · (ecef(anchor) − ecef(cellAnchor))
 *   rotation    = quat( P · (B_Cᵀ · B_A) · R · Pᵀ )
 *   scale       = (sx, sz, sy)                       // P·S·Pᵀ, signs cancel
 * </pre>
 * The translation is the anchor's exact position in the cell frame, the
 * same geodetic → ECEF → cell-ENU conversion {@code CellFrame} applies to
 * every vertex of explicit geometry. {@code B_Cᵀ · B_A} realigns the
 * instance's own east/north/up axes with the cell's: the two frames differ
 * by the angle the instance subtends at the Earth's center (about 0.09° at
 * 10 km), and without it an instance far from the cell anchor would stand
 * tilted by that angle against the baked geometry around it.
 * <p>
 * This keeps instanced geometry aligned with its baked neighbours, and
 * toggling {@code --implicit-geometry-instancing} does not move instance
 * <em>placement</em>: the baked path converts each prototype vertex to
 * degrees at the reference point and from there exactly, which differs from
 * the rigid placement here only by the curvature across the prototype
 * itself (below a millimeter for a prototype of 100 m). The two paths
 * can still differ in weld granularity and shading normals; see
 * {@code InstancedNodeEncoder.buildBatchGeometry} and the textured
 * up-normal note in {@code GlbPrimitiveBuilder.build}.
 * <p>
 * The prototype mesh itself is encoded with the same {@code P} axis swap
 * (X=east, Y=up, Z=−north at identity scale), which is what makes the
 * {@code P·R·Pᵀ} conjugation the exact per-instance complement.
 */
final class InstanceTransformEncoder {

    /** One instance's TRS row set, ready for the instancing accessors. */
    record InstanceTrs(float[] translation, float[] rotation, float[] scale) {
    }

    private InstanceTransformEncoder() {
    }

    static InstanceTrs encode(double[] anchor, float[] rotationEnu, float[] scaleEnu,
                              double[] cellAnchor) {
        // Exact position of the instance anchor in the cell frame.
        GeoTransform.EnuBasis cellBasis = GeoTransform.EnuBasis.at(cellAnchor[0], cellAnchor[1]);
        double[] cellEcef = GeoTransform.geodeticToEcef(cellAnchor[0], cellAnchor[1], cellAnchor[2]);
        double[] anchorEcef = GeoTransform.geodeticToEcef(anchor[0], anchor[1], anchor[2]);
        double[] t = new double[3];
        cellBasis.rotateEcefToEnu(anchorEcef[0] - cellEcef[0], anchorEcef[1] - cellEcef[1],
                anchorEcef[2] - cellEcef[2], t);
        double te = t[0], tn = t[1], tu = t[2];

        // Alignment B_Cᵀ·B_A of the anchor's ENU axes with the cell's: its
        // column j is the anchor's j-th ENU axis expressed in the cell frame.
        GeoTransform.EnuBasis anchorBasis = GeoTransform.EnuBasis.at(anchor[0], anchor[1]);
        double[][] align = new double[3][3];
        double[] axis = new double[3];
        for (int col = 0; col < 3; col++) {
            anchorBasis.rotateEnuToEcef(col == 0 ? 1 : 0, col == 1 ? 1 : 0, col == 2 ? 1 : 0, axis);
            cellBasis.rotateEcefToEnu(axis[0], axis[1], axis[2], t);
            for (int row = 0; row < 3; row++) {
                align[row][col] = t[row];
            }
        }

        // Payload rotation, realigned to the cell frame.
        double[][] payload = quaternionToMatrix(rotationEnu);
        double[][] r = new double[3][3];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                r[row][col] = align[row][0] * payload[0][col]
                        + align[row][1] * payload[1][col]
                        + align[row][2] * payload[2][col];
            }
        }

        // Conjugate the cell-ENU rotation by the ENU→glTF axis map
        // P = [[1,0,0],[0,0,1],[0,-1,0]]. P·M·Pᵀ permutes rows (0,2,1) and
        // columns (0,2,1) with sign flips on the moved row/column: written
        // out directly instead of two generic multiplies.
        double[][] g = new double[][]{
                {r[0][0], r[0][2], -r[0][1]},
                {r[2][0], r[2][2], -r[2][1]},
                {-r[1][0], -r[1][2], r[1][1]}
        };
        double[] q = GeoTransform.matrixToQuaternion(
                g[0][0], g[0][1], g[0][2],
                g[1][0], g[1][1], g[1][2],
                g[2][0], g[2][1], g[2][2]);

        return new InstanceTrs(
                new float[]{(float) te, (float) tu, (float) -tn},
                new float[]{(float) q[0], (float) q[1], (float) q[2], (float) q[3]},
                new float[]{scaleEnu[0], scaleEnu[2], scaleEnu[1]});
    }

    /** Unit quaternion [x, y, z, w] → 3×3 rotation matrix. */
    private static double[][] quaternionToMatrix(float[] q) {
        double x = q[0], y = q[1], z = q[2], w = q[3];
        return new double[][]{
                {1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)},
                {2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)},
                {2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)}
        };
    }
}
