/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.encoder.tiles3d;

import org.citydb.vis.scene.BoundingVolume;
import org.citydb.vis.util.GeoTransform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of the geodetic {@link CellFrame}: a vertex converted to
 * cell-local ENU meters and then pushed through the cell's tile transform
 * must end up at the vertex's true ECEF position, however far it is from the
 * cell center. The reference ECEF position is computed here from the WGS84
 * defining parameters, independently of {@code GeoTransform}.
 */
class CellFrameTest {
    private static final double[] CELL_CENTER = {9.17, 48.78, 250.0};

    // WGS84 defining parameters; e² is derived from the flattening here, not
    // taken from the production constant.
    private static final double A = 6_378_137.0;
    private static final double F = 1 / 298.257223563;
    private static final double E2 = F * (2 - F);

    private static double[] referenceEcef(double lonDeg, double latDeg, double height) {
        double lon = Math.toRadians(lonDeg);
        double lat = Math.toRadians(latDeg);
        double n = A / Math.sqrt(1 - E2 * Math.sin(lat) * Math.sin(lat));
        return new double[]{
                (n + height) * Math.cos(lat) * Math.cos(lon),
                (n + height) * Math.cos(lat) * Math.sin(lon),
                (n * (1 - E2) + height) * Math.sin(lat)
        };
    }

    /** Apply the cell's column-major ENU-to-ECEF tile transform to an ENU point. */
    private static double[] applyTileTransform(double[] enu) {
        double[] m = GeoTransform.enuToEcefMatrix(CELL_CENTER);
        return new double[]{
                m[0] * enu[0] + m[4] * enu[1] + m[8] * enu[2] + m[12],
                m[1] * enu[0] + m[5] * enu[1] + m[9] * enu[2] + m[13],
                m[2] * enu[0] + m[6] * enu[1] + m[10] * enu[2] + m[14]
        };
    }

    /**
     * Convert the vertex the way the encoder does: as a float offset from the
     * node center (the welder's output), through the frame.
     */
    private static double[] toCellEnu(double[] nodeCenter, double[] vertex) {
        BoundingVolume mbs = BoundingVolume.ofBoundingBox(
                nodeCenter[0], nodeCenter[1], nodeCenter[2],
                nodeCenter[0], nodeCenter[1], nodeCenter[2]);
        float[] welded = {
                (float) (vertex[0] - nodeCenter[0]),
                (float) (vertex[1] - nodeCenter[1]),
                (float) (vertex[2] - nodeCenter[2])
        };
        double[] enu = new double[3];
        CellFrame.from(mbs, CELL_CENTER).toEnu(welded, enu);
        return enu;
    }

    private static void assertReachesTruePosition(double[] nodeCenter, double[] vertex, double tolerance) {
        double[] actual = applyTileTransform(toCellEnu(nodeCenter, vertex));
        double[] expected = referenceEcef(vertex[0], vertex[1], vertex[2]);
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(expected[axis], actual[axis], tolerance, "ECEF axis " + axis);
        }
    }

    @Test
    void cellCenterMapsToTheOrigin() {
        double[] enu = toCellEnu(CELL_CENTER, CELL_CENTER);
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(0.0, enu[axis], 1e-6, "ENU axis " + axis);
        }
    }

    @Test
    void nearbyVertexReachesItsTruePosition() {
        // ~75 m east, ~55 m north, 20 m up; welded relative to the cell center.
        assertReachesTruePosition(CELL_CENTER, new double[]{9.171, 48.7805, 270.0}, 1e-3);
    }

    /**
     * About 10 km east and 10 km north of the cell center, in a node whose
     * own center lies 5 km out: far enough for the flat-cell model to be off
     * by meters. The tolerance covers the resolution of the float degree
     * offsets at that distance (about 1 mm).
     */
    @Test
    void distantVertexReachesItsTruePosition() {
        double[] nodeCenter = {9.24, 48.83, 300.0};
        double[] vertex = {9.3062, 48.87, 320.0};
        assertReachesTruePosition(nodeCenter, vertex, 5e-3);
    }

    /**
     * The curvature the flat-cell model ignored: a vertex 14 km from the cell
     * center at the cell center's own height lies about d²/2R = 15 m below
     * the cell's tangent plane.
     */
    @Test
    void distantVertexDropsBelowTheTangentPlane() {
        double[] vertex = {9.3062, 48.87, CELL_CENTER[2]};
        double[] enu = toCellEnu(CELL_CENTER, vertex);
        double distance = Math.hypot(enu[0], enu[1]);
        assertEquals(-distance * distance / (2 * A), enu[2], 0.1);
        assertTrue(enu[2] < -10, "expected a drop of well over 10 m, got " + enu[2]);
    }

    @Test
    void prototypeFramesOnlyScale() {
        double[] enu = new double[3];
        CellFrame.identity().toEnu(new float[]{1.5f, -2f, 3f}, enu);
        assertEquals(1.5, enu[0]);
        assertEquals(-2.0, enu[1]);
        assertEquals(3.0, enu[2]);

        CellFrame.scaled(2.0).toEnu(new float[]{1.5f, -2f, 3f}, enu);
        assertEquals(3.0, enu[0]);
        assertEquals(-4.0, enu[1]);
        assertEquals(6.0, enu[2]);
    }
}
