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
 * sizes and radii are in meters. Degree-to-meter conversion uses the WGS84
 * ellipsoid's tangent-plane scale at the box center
 * ({@link GeoTransform#metersPerDegreeLat} / {@link GeoTransform#metersPerDegreeLon}).
 */
public class BoundingVolume {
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
     * OBB half-size in meters along the OBB's local axes (east, north, up).
     * Since the box is axis-aligned in geographic coordinates, half-extents
     * are simply the AABB half-widths converted from degrees to meters.
     */
    public double[] toObbHalfSize() {
        double halfX = (maxX - minX) / 2 * GeoTransform.metersPerDegreeLon(centerY);
        double halfY = (maxY - minY) / 2 * GeoTransform.metersPerDegreeLat(centerY);
        double halfZ = (maxZ - minZ) / 2;
        return new double[]{halfX, halfY, halfZ};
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
