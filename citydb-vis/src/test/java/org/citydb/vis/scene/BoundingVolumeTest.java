/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.scene;

import org.citydb.vis.util.GeoTransform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The I3S oriented bounding box must contain the geographic AABB it is
 * derived from — a curved patch of the ellipsoid — whatever the size and
 * location of the node. Containment is checked by sampling the AABB densely
 * and converting every sample into the box's own frame with formulas written
 * out here from the WGS84 defining parameters, independently of
 * {@code GeoTransform}.
 */
class BoundingVolumeTest {
    private static final double A = 6_378_137.0;
    private static final double F = 1 / 298.257223563;
    private static final double E2 = F * (2 - F);
    private static final int STEPS = 40;

    private static double[] ecef(double lonDeg, double latDeg, double height) {
        double lon = Math.toRadians(lonDeg);
        double lat = Math.toRadians(latDeg);
        double n = A / Math.sqrt(1 - E2 * Math.sin(lat) * Math.sin(lat));
        return new double[]{
                (n + height) * Math.cos(lat) * Math.cos(lon),
                (n + height) * Math.cos(lat) * Math.sin(lon),
                (n * (1 - E2) + height) * Math.sin(lat)
        };
    }

    /** Position of a geodetic point in the east/north/up frame at the box center. */
    private static double[] toBoxFrame(BoundingVolume bv, double lonDeg, double latDeg, double height) {
        double[] c = bv.toObbCenter();
        double[] origin = ecef(c[0], c[1], c[2]);
        double[] p = ecef(lonDeg, latDeg, height);
        double dx = p[0] - origin[0], dy = p[1] - origin[1], dz = p[2] - origin[2];
        double lon = Math.toRadians(c[0]);
        double lat = Math.toRadians(c[1]);
        return new double[]{
                -Math.sin(lon) * dx + Math.cos(lon) * dy,
                -Math.sin(lat) * Math.cos(lon) * dx - Math.sin(lat) * Math.sin(lon) * dy + Math.cos(lat) * dz,
                Math.cos(lat) * Math.cos(lon) * dx + Math.cos(lat) * Math.sin(lon) * dy + Math.sin(lat) * dz
        };
    }

    /** Largest absolute coordinate per axis over a dense sampling of the AABB. */
    private static double[] sampledExtent(BoundingVolume bv) {
        double[] extent = new double[3];
        for (int i = 0; i <= STEPS; i++) {
            double lon = bv.getMinX() + (bv.getMaxX() - bv.getMinX()) * i / STEPS;
            for (int j = 0; j <= STEPS; j++) {
                double lat = bv.getMinY() + (bv.getMaxY() - bv.getMinY()) * j / STEPS;
                for (double height : new double[]{bv.getMinZ(), bv.getMaxZ()}) {
                    double[] p = toBoxFrame(bv, lon, lat, height);
                    for (int axis = 0; axis < 3; axis++) {
                        extent[axis] = Math.max(extent[axis], Math.abs(p[axis]));
                    }
                }
            }
        }
        return extent;
    }

    /**
     * The box must contain every sample, and must not be noticeably larger
     * than the samples require (0.01 % of slack plus a millimeter).
     */
    private static void assertContainsTightly(BoundingVolume bv) {
        double[] half = bv.toObbHalfSize();
        double[] extent = sampledExtent(bv);
        for (int axis = 0; axis < 3; axis++) {
            assertTrue(half[axis] >= extent[axis],
                    "axis " + axis + ": half-size " + half[axis] + " < sampled extent " + extent[axis]);
            assertTrue(half[axis] <= extent[axis] * 1.0001 + 1e-3,
                    "axis " + axis + ": half-size " + half[axis] + " far above sampled extent " + extent[axis]);
        }
    }

    /** A box of roughly the given edge length in meters around a center, 60 m high. */
    private static BoundingVolume box(double lon, double lat, double edgeMeters) {
        double dLat = edgeMeters / 111_000.0 / 2;
        double dLon = dLat / Math.max(Math.cos(Math.toRadians(lat)), 0.05);
        return BoundingVolume.ofBoundingBox(lon - dLon, lat - dLat, 100, lon + dLon, lat + dLat, 160);
    }

    @Test
    void containsSmallNode() {
        assertContainsTightly(box(13.03, 52.33, 300));
    }

    @Test
    void containsLargeNodeAtMidLatitude() {
        assertContainsTightly(box(13.03, 52.33, 10_000));
        assertContainsTightly(box(13.03, 52.33, 50_000));
    }

    /** Far beyond any realistic node: a whole country in one box. */
    @Test
    void containsCountrySizedNode() {
        assertContainsTightly(box(10.0, 51.0, 800_000));
        assertContainsTightly(box(134.0, -25.0, 800_000));
    }

    @Test
    void containsLargeNodeInSouthernHemisphere() {
        assertContainsTightly(box(151.2, -33.9, 20_000));
    }

    /** Meridian convergence is strongest at high latitudes. */
    @Test
    void containsLargeNodeAtHighLatitude() {
        assertContainsTightly(box(18.9, 78.2, 20_000));
        assertContainsTightly(box(-45.0, -75.0, 20_000));
    }

    /**
     * A box crossing the equator is widest on the equator, not at its
     * corners: off-center, symmetric, and several degrees wide.
     */
    @Test
    void containsNodeCrossingTheEquator() {
        assertContainsTightly(BoundingVolume.ofBoundingBox(-78.55, -0.02, 2800, -78.40, 0.11, 2900));
        assertContainsTightly(BoundingVolume.ofBoundingBox(-78.55, -0.09, 2800, -78.40, 0.09, 2900));
        assertContainsTightly(BoundingVolume.ofBoundingBox(30.0, -3.0, 0, 34.0, 2.0, 500));
    }

    @Test
    void containsNodeCrossingTheAntimeridianSideOfTheGlobe() {
        assertContainsTightly(box(179.3, -16.8, 20_000));
    }

    /**
     * What the measurement adds over converting the half-widths at the
     * center: for a 10 km node the curvature amounts to meters in every
     * direction, most of it in the vertical.
     */
    @Test
    void largeNodeNeedsMoreThanTheFlatHalfWidths() {
        BoundingVolume bv = box(13.03, 52.33, 10_000);
        double[] half = bv.toObbHalfSize();
        double flatEast = (bv.getMaxX() - bv.getMinX()) / 2 * GeoTransform.metersPerDegreeLon(bv.getCenterY());
        double flatNorth = (bv.getMaxY() - bv.getMinY()) / 2 * GeoTransform.metersPerDegreeLat(bv.getCenterY());
        double flatUp = (bv.getMaxZ() - bv.getMinZ()) / 2;
        assertTrue(half[0] > flatEast + 1, "east: " + half[0] + " vs flat " + flatEast);
        assertTrue(half[1] > flatNorth + 1, "north: " + half[1] + " vs flat " + flatNorth);
        // Sagitta of the half diagonal: d²/2R with d = 5 km · √2.
        assertEquals(flatUp + 5000.0 * 5000.0 * 2 / (2 * A), half[2], 0.3);
    }

    @Test
    void smallNodeKeepsItsFlatHalfWidths() {
        BoundingVolume bv = box(13.03, 52.33, 300);
        double[] half = bv.toObbHalfSize();
        assertEquals((bv.getMaxX() - bv.getMinX()) / 2 * GeoTransform.metersPerDegreeLon(bv.getCenterY()),
                half[0], 0.01);
        assertEquals((bv.getMaxY() - bv.getMinY()) / 2 * GeoTransform.metersPerDegreeLat(bv.getCenterY()),
                half[1], 0.01);
        assertEquals(30.0, half[2], 0.01);
    }
}
