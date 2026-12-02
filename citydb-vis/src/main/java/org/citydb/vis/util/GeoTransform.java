/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences (HFT Stuttgart) <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.util;

public class GeoTransform {
    public static final double WGS84_A = 6_378_137.0;
    public static final double WGS84_E2 = 0.00669437999014;

    private GeoTransform() {
    }

    /**
     * Length in meters of one degree of latitude on the WGS84 ellipsoid at
     * the given latitude: {@code (π/180) · M}, with the meridian radius of
     * curvature {@code M = a(1 − e²) / (1 − e² sin²φ)^1.5}. Ranges from
     * 110,574 m at the equator to 111,694 m at the poles.
     * <p>
     * Together with {@link #metersPerDegreeLon} this is the exact first-order
     * (tangent-plane) scale of geographic coordinates at that latitude, i.e.
     * the north/east columns of the Jacobian that {@link #enuToEcefMatrix}
     * is built around. A spherical constant (111,320 m) is off by up to
     * 0.67% north-south and 0.34% east-west, which is meters per kilometer.
     */
    public static double metersPerDegreeLat(double latDeg) {
        double sinLat = Math.sin(Math.toRadians(latDeg));
        double w2 = 1 - WGS84_E2 * sinLat * sinLat;
        return Math.toRadians(1) * WGS84_A * (1 - WGS84_E2) / (w2 * Math.sqrt(w2));
    }

    /**
     * Length in meters of one degree of longitude on the WGS84 ellipsoid at
     * the given latitude: {@code (π/180) · N · cos φ}, with the prime-vertical
     * radius of curvature {@code N = a / sqrt(1 − e² sin²φ)}. 111,319 m at
     * the equator, zero at the poles.
     */
    public static double metersPerDegreeLon(double latDeg) {
        double latRad = Math.toRadians(latDeg);
        double sinLat = Math.sin(latRad);
        return Math.toRadians(1) * WGS84_A * Math.cos(latRad) / Math.sqrt(1 - WGS84_E2 * sinLat * sinLat);
    }

    /**
     * Precomputed sin/cos of longitude and latitude for a reference point,
     * together with the rotation that maps an ENU-basis vector at that point
     * into ECEF.
     */
    public record EnuBasis(double sinLon, double cosLon, double sinLat, double cosLat) {
        public static EnuBasis at(double centerLonDeg, double centerLatDeg) {
            double lonRad = Math.toRadians(centerLonDeg);
            double latRad = Math.toRadians(centerLatDeg);
            return new EnuBasis(Math.sin(lonRad), Math.cos(lonRad),
                    Math.sin(latRad), Math.cos(latRad));
        }

        /**
         * Rotate an ENU-basis normal (east, north, up) into ECEF, writing the
         * result to {@code out}. Only the 3x3 rotation is applied — pure
         * normal rotation, no translation.
         */
        public void rotateNormalToEcef(float[] enuNormal, float[] out) {
            double ne = enuNormal[0], nn = enuNormal[1], nu = enuNormal[2];
            out[0] = (float) (-sinLon * ne - sinLat * cosLon * nn + cosLat * cosLon * nu);
            out[1] = (float) (cosLon * ne - sinLat * sinLon * nn + cosLat * sinLon * nu);
            out[2] = (float) (cosLat * nn + sinLat * nu);
        }

        /**
         * Rotate an ENU-basis vector (east, north, up) into ECEF, writing the
         * result to {@code out}. Double-precision counterpart of
         * {@link #rotateNormalToEcef}.
         */
        public void rotateEnuToEcef(double e, double n, double u, double[] out) {
            out[0] = -sinLon * e - sinLat * cosLon * n + cosLat * cosLon * u;
            out[1] = cosLon * e - sinLat * sinLon * n + cosLat * sinLon * u;
            out[2] = cosLat * n + sinLat * u;
        }

        /**
         * Rotate an ECEF vector onto the ENU axes (east, north, up) at this
         * basis's reference point, writing the result to {@code out}. The
         * inverse (transpose) of the rotation in
         * {@link GeoTransform#enuToEcefMatrix}; applied to the ECEF offset of
         * a point from the reference point it yields that point's exact
         * position in the local frame.
         */
        public void rotateEcefToEnu(double x, double y, double z, double[] out) {
            out[0] = -sinLon * x + cosLon * y;
            out[1] = -sinLat * cosLon * x - sinLat * sinLon * y + cosLat * z;
            out[2] = cosLat * cosLon * x + cosLat * sinLon * y + sinLat * z;
        }

        /**
         * Write the ECEF unit vector pointing along the ENU "up" axis at this
         * basis's reference point — i.e. the local vertical (radially outward
         * from the WGS84 ellipsoid center). Specialised form of
         * {@link #rotateNormalToEcef} with input {@code (0, 0, 1)}; precomputed
         * to avoid the redundant multiplications.
         */
        public void fillUpInEcef(float[] out) {
            out[0] = (float) (cosLat * cosLon);
            out[1] = (float) (cosLat * sinLon);
            out[2] = (float) sinLat;
        }

        /**
         * Unit quaternion (x, y, z, w) representing the rotation that maps an
         * ENU-aligned local frame at this basis's reference point into ECEF
         * world coordinates. Used by the I3S OBB encoder so that a box with
         * half-extents along ENU (east / north / up) is correctly oriented
         * in ECEF for all I3S clients (Cesium, ArcGIS Pro, ArcGIS Maps SDK).
         * <p>
         * Derived by matrix→quaternion conversion of the 3×3 rotation whose
         * columns are the ENU basis vectors in ECEF (same convention as
         * {@link GeoTransform#enuToEcefMatrix}; the rotation matches Esri's
         * own samples like NYC where every per-node OBB quaternion is non-
         * identity even though the box is axis-aligned with local ENU).
         */
        public double[] enuToEcefQuaternion() {
            // M = [east | north | up] (columns) in ECEF.
            double m00 = -sinLon,            m01 = -sinLat * cosLon, m02 = cosLat * cosLon;
            double m10 =  cosLon,            m11 = -sinLat * sinLon, m12 = cosLat * sinLon;
            double m20 =  0,                 m21 =  cosLat,          m22 = sinLat;
            return matrixToQuaternion(m00, m01, m02, m10, m11, m12, m20, m21, m22);
        }
    }

    /**
     * Rotation matrix (row-major args) → unit quaternion [x, y, z, w].
     * Shepperd / Shoemake branch selection: pick the branch that maximises
     * the divisor so the result stays well-conditioned for any rotation
     * (the trace-positive branch alone collapses for some rotation families,
     * e.g. ENU→ECEF near the equator / poles).
     */
    public static double[] matrixToQuaternion(double m00, double m01, double m02,
                                              double m10, double m11, double m12,
                                              double m20, double m21, double m22) {
        double x, y, z, w;
        double trace = m00 + m11 + m22;
        if (trace > 0) {
            double s = Math.sqrt(trace + 1.0) * 2;
            w = 0.25 * s;
            x = (m21 - m12) / s;
            y = (m02 - m20) / s;
            z = (m10 - m01) / s;
        } else if (m00 > m11 && m00 > m22) {
            double s = Math.sqrt(1.0 + m00 - m11 - m22) * 2;
            w = (m21 - m12) / s;
            x = 0.25 * s;
            y = (m01 + m10) / s;
            z = (m02 + m20) / s;
        } else if (m11 > m22) {
            double s = Math.sqrt(1.0 + m11 - m00 - m22) * 2;
            w = (m02 - m20) / s;
            x = (m01 + m10) / s;
            y = 0.25 * s;
            z = (m12 + m21) / s;
        } else {
            double s = Math.sqrt(1.0 + m22 - m00 - m11) * 2;
            w = (m10 - m01) / s;
            x = (m02 + m20) / s;
            y = (m12 + m21) / s;
            z = 0.25 * s;
        }
        double norm = Math.sqrt(x * x + y * y + z * z + w * w);
        return new double[]{x / norm, y / norm, z / norm, w / norm};
    }

    /**
     * WGS84 geodetic coordinates (degrees, ellipsoidal height in meters) to
     * ECEF [x, y, z] meters.
     */
    public static double[] geodeticToEcef(double lonDeg, double latDeg, double height) {
        EnuBasis b = EnuBasis.at(lonDeg, latDeg);
        double N = WGS84_A / Math.sqrt(1 - WGS84_E2 * b.sinLat * b.sinLat);
        return new double[]{
                (N + height) * b.cosLat * b.cosLon,
                (N + height) * b.cosLat * b.sinLon,
                (N * (1 - WGS84_E2) + height) * b.sinLat
        };
    }

    public static double[] enuToEcefMatrix(double[] center) {
        EnuBasis b = EnuBasis.at(center[0], center[1]);
        double[] origin = geodeticToEcef(center[0], center[1], center[2]);

        return new double[]{
                -b.sinLon, b.cosLon, 0, 0,
                -b.sinLat * b.cosLon, -b.sinLat * b.sinLon, b.cosLat, 0,
                b.cosLat * b.cosLon, b.cosLat * b.sinLon, b.sinLat, 0,
                origin[0], origin[1], origin[2], 1
        };
    }
}
