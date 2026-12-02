/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.scene;

import org.citydb.vis.util.GeoTransform;

/**
 * Axis-aligned bounding volume in EPSG:4326 geographic coordinates.
 * <p>
 * Stores the source AABB (min/max in degrees/meters) and derives both
 * MBS (Minimum Bounding Sphere) and OBB (Oriented Bounding Box) on demand.
 * The I3S writer emits OBB on every node; the OBB is encoded as (center in
 * geographic, half-size in meters along local ENU east/north/up, quaternion
 * = ENU→ECEF rotation at center). All I3S clients (Cesium, ArcGIS Pro /
 * Maps SDK / Online) interpret the half-size axes via the quaternion, so
 * an identity quaternion would only be correct at (0°N, 0°E); everywhere
 * else it leaves the box misoriented in ECEF, which breaks frustum culling
 * and pick-ray broad-phase.
 * <p>
 * For EPSG:4326 the center is in (longitude, latitude, altitude) but
 * sizes and radii are in meters. The MBS radius converts the AABB's
 * half-widths with the WGS84 ellipsoid's tangent-plane scale at the box
 * center ({@link GeoTransform#metersPerDegreeLat} /
 * {@link GeoTransform#metersPerDegreeLon}); it only feeds the geometric
 * error, where the curvature it ignores is irrelevant. The OBB half-sizes
 * are measured exactly, see {@link #toObbHalfSize()}.
 */
public class BoundingVolume {
    // Relative enlargement of the measured OBB half-sizes; see toObbHalfSize.
    private static final double OBB_MARGIN = 1 + 1e-6;

    // Source AABB (degrees for X/Y, meters for Z)
    private final double minX, minY, minZ;
    private final double maxX, maxY, maxZ;

    // Derived MBS
    private final double centerX, centerY, centerZ;
    private final double radius;

    private BoundingVolume(double minX, double minY, double minZ,
                           double maxX, double maxY, double maxZ,
                           double centerX, double centerY, double centerZ,
                           double radius) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.radius = radius;
    }

    /**
     * Create a bounding volume from an axis-aligned bounding box in
     * geographic coordinates (EPSG:4326).
     */
    public static BoundingVolume ofBoundingBox(double minX, double minY, double minZ,
                                               double maxX, double maxY, double maxZ) {
        double cx = (minX + maxX) / 2;
        double cy = (minY + maxY) / 2;
        double cz = (minZ + maxZ) / 2;

        double dxMeters = (maxX - minX) * GeoTransform.metersPerDegreeLon(cy);
        double dyMeters = (maxY - minY) * GeoTransform.metersPerDegreeLat(cy);
        double dzMeters = maxZ - minZ;

        double radius = Math.sqrt(dxMeters * dxMeters + dyMeters * dyMeters + dzMeters * dzMeters) / 2;
        return new BoundingVolume(minX, minY, minZ, maxX, maxY, maxZ,
                cx, cy, cz, radius);
    }

    // ---- AABB accessors ----------------------------------------------------

    public double getMinX() { return minX; }
    public double getMinY() { return minY; }
    public double getMinZ() { return minZ; }
    public double getMaxX() { return maxX; }
    public double getMaxY() { return maxY; }
    public double getMaxZ() { return maxZ; }

    // ---- MBS accessors -----------------------------------------------------

    public double getCenterX() { return centerX; }
    public double getCenterY() { return centerY; }
    public double getCenterZ() { return centerZ; }
    public double getRadius() { return radius; }

    // ---- OBB accessors -----------------------------------------------------

    /** OBB center: [lon°, lat°, alt m]. */
    public double[] toObbCenter() {
        return new double[]{centerX, centerY, centerZ};
    }

    /**
     * OBB half-size in meters along the OBB's local axes (east, north, up
     * at {@link #toObbCenter()}), large enough for the box to contain the
     * whole geographic AABB.
     * <p>
     * The AABB is a curved patch of the ellipsoid, not a flat box: seen from
     * the tangent plane at its center, its corners sink below the plane by
     * the sagitta d²/2R, and its parallels bend towards the pole. Converting
     * the half-widths from degrees to meters at the center ignores both and
     * leaves the far parts of a large node outside the box (by meters for a
     * node 10 km across), where clients cull or fail to pick them.
     * <p>
     * The half-sizes are therefore measured: the eight corners of the AABB
     * are converted exactly into the box's own frame, and the largest
     * absolute coordinate per axis is taken. The center stays where it is —
     * the node's vertices are stored relative to it — so the box is
     * symmetric, and for a symmetric box the corners hold every extreme:
     * east is largest at the corners nearest the equator, north at the
     * pole-side corners, down at the bottom corners. The AABB does reach
     * further than its corners in two places, at the top center and at the
     * midpoint of the equator-side edge (whose ends bend back), but in both
     * the opposite side reaches further still, so the symmetric box covers
     * them — with some slack at the top. The one exception is a box that
     * crosses the equator: it is widest on the equator itself, which is
     * therefore measured as well.
     */
    public double[] toObbHalfSize() {
        GeoTransform.EnuBasis basis = GeoTransform.EnuBasis.at(centerX, centerY);
        double[] center = GeoTransform.geodeticToEcef(centerX, centerY, centerZ);
        double[] lons = {minX, maxX};
        double[] lats = minY < 0 && maxY > 0
                ? new double[]{minY, 0, maxY}
                : new double[]{minY, maxY};
        double[] heights = {minZ, maxZ};

        double[] half = new double[3];
        double[] enu = new double[3];
        for (double lon : lons) {
            for (double lat : lats) {
                for (double height : heights) {
                    double[] ecef = GeoTransform.geodeticToEcef(lon, lat, height);
                    basis.rotateEcefToEnu(ecef[0] - center[0], ecef[1] - center[1],
                            ecef[2] - center[2], enu);
                    for (int axis = 0; axis < 3; axis++) {
                        half[axis] = Math.max(half[axis], Math.abs(enu[axis]));
                    }
                }
            }
        }

        // Margin against rounding, and for the little the ellipsoid's
        // flattening shifts the extremes off the measured points.
        for (int axis = 0; axis < 3; axis++) {
            half[axis] *= OBB_MARGIN;
        }
        return half;
    }

    /**
     * OBB quaternion (x, y, z, w): rotation from the box's local ENU frame
     * at {@link #toObbCenter()} into ECEF. With {@link #toObbHalfSize()}
     * expressed along east / north / up, applying this quaternion is what
     * actually places the box in world coordinates — an identity quaternion
     * would only be correct at (0°N, 0°E) and leaves geometry mis-bounded
     * everywhere else (frustum culling drops visible buildings; pick rays
     * miss). Verified against Esri's NYC reference dataset, which emits a
     * non-identity per-node quaternion of the same form.
     */
    public double[] toObbQuaternion() {
        return GeoTransform.EnuBasis.at(centerX, centerY).enuToEcefQuaternion();
    }

    // ---- Merge -------------------------------------------------------------

    /**
     * Merge two bounding volumes by merging their AABBs and recomputing
     * the MBS from the merged AABB.
     */
    public BoundingVolume merge(BoundingVolume other) {
        if (radius == 0) return other;
        if (other.radius == 0) return this;

        return ofBoundingBox(
                Math.min(minX, other.minX), Math.min(minY, other.minY),
                Math.min(minZ, other.minZ),
                Math.max(maxX, other.maxX), Math.max(maxY, other.maxY),
                Math.max(maxZ, other.maxZ));
    }
}
