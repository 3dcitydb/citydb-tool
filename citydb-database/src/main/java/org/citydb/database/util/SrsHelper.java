/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.util;

import org.citydb.config.common.SrsReference;
import org.citydb.core.exception.UncheckedException;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.srs.AxisOrder;
import org.citydb.database.srs.SpatialReference;
import org.citydb.database.srs.SpatialReferenceType;
import org.citydb.database.srs.SrsException;
import org.citydb.database.srs.SrsUnit;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.cs.AxisDirection;
import org.geotools.api.referencing.cs.CoordinateSystem;
import org.geotools.measure.Units;
import org.geotools.referencing.CRS;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.measure.Unit;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public abstract class SrsHelper {
    private static final Pattern HTTP_PATTERN = Pattern.compile(
            "https?://www.opengis.net/(?:def/crs/[^/]+?/[^/]+?/|gml/srs/epsg.xml#)([^/]+?)(?:/.*)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HTTP_COMPOUND_PATTERN = Pattern.compile(
            "https?://www.opengis.net/def/crs-compound\\?(?:.*&)?1=([^&]+)(?:&.*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern URN_PATTERN = Pattern.compile(
            "urn:ogc:def:crs(?:,crs)?:[^:]+?:[^:]*?:([^,]+?)(?:,.*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern EPSG_PATTERN = Pattern.compile(
            "EPSG:([0-9]+)(?:\\+[0-9]+)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern OGC_PATTERN = Pattern.compile("OGC:(CRS84h?)", Pattern.CASE_INSENSITIVE);

    protected final DatabaseAdapter adapter;
    private final Logger logger = LoggerFactory.getLogger(SrsHelper.class);
    private final Map<String, Integer> identifiers = new ConcurrentHashMap<>();
    private final Map<String, SpatialReference> spatialReferences = new ConcurrentHashMap<>();
    private final AtomicBoolean epsgWarningLogged = new AtomicBoolean();

    protected SrsHelper(DatabaseAdapter adapter) {
        this.adapter = adapter;
    }

    public abstract Optional<SpatialReference> getDatabaseSrs(String schemaName, Connection connection) throws SQLException;

    protected abstract SpatialReference getSpatialReference(int srid, String identifier, Connection connection) throws SQLException;

    protected abstract SpatialReferenceType getSpatialReferenceType(String type);

    public SpatialReference getSpatialReference(int srid) throws SrsException, SQLException {
        return getSpatialReference(srid, getDefaultIdentifier(srid));
    }

    public SpatialReference getSpatialReference(String identifier) throws SrsException, SQLException {
        return getSpatialReference(parseSRID(identifier), identifier);
    }

    public SpatialReference getSpatialReference(int srid, String identifier) throws SrsException, SQLException {
        SpatialReference databaseSrs = adapter.getDatabaseMetadata().getSpatialReference();
        String key = srid + "/" + identifier;

        if (srid == databaseSrs.getSRID()) {
            if (identifier == null || databaseSrs.getIdentifier().equals(identifier)) {
                return databaseSrs;
            }

            return spatialReferences.computeIfAbsent(key, k -> SpatialReference.of(
                    srid,
                    databaseSrs.getType(),
                    databaseSrs.getName(),
                    identifier,
                    databaseSrs.getWKT()));
        }

        try {
            return spatialReferences.computeIfAbsent(key, k -> {
                try {
                    return loadSpatialReference(srid, identifier);
                } catch (Exception e) {
                    throw UncheckedException.wrap(e);
                }
            });
        } catch (Exception e) {
            throw UncheckedException.unwrap(e, SrsException.class, SQLException.class);
        }
    }

    public Optional<SpatialReference> getSpatialReference(SrsReference reference) throws SrsException, SQLException {
        if (reference != null) {
            if (reference.getSRID().isPresent()) {
                return Optional.of(getSpatialReference(reference.getSRID().get(),
                        reference.getIdentifier().orElse(null)));
            } else if (reference.getIdentifier().isPresent()) {
                return Optional.of(getSpatialReference(reference.getIdentifier().get()));
            }
        }

        return Optional.empty();
    }

    private SpatialReference loadSpatialReference(int srid, String identifier) throws SrsException, SQLException {
        try (Connection connection = adapter.getPool().getConnection()) {
            SpatialReference srs = getSpatialReference(srid, identifier, connection);
            if (srs == null) {
                throw new SrsException("The SRID " + srid + " is not supported by the database.");
            }

            return srs;
        }
    }

    public Optional<SpatialReference> getSpatialReference(org.citydb.model.geometry.SrsReference reference) throws SrsException, SQLException {
        if (reference != null) {
            if (reference.getSRID().isPresent()) {
                return Optional.of(getSpatialReference(reference.getSRID().get(),
                        reference.getSrsIdentifier().orElse(null)));
            } else if (reference.getSrsIdentifier().isPresent()) {
                return Optional.of(getSpatialReference(reference.getSrsIdentifier().get()));
            }
        }

        return Optional.empty();
    }

    public String getDefaultIdentifier(int srid) {
        return "http://www.opengis.net/def/crs/EPSG/0/" + srid;
    }

    public int parseSRID(String identifier) throws SrsException {
        if (identifier == null || identifier.isEmpty()) {
            throw new SrsException("Unknown SRS identifier schema '" + identifier + "'.");
        }

        try {
            return identifiers.computeIfAbsent(identifier, k -> {
                try {
                    return parseCode(getCode(k), k);
                } catch (SrsException e) {
                    throw UncheckedException.wrap(e);
                }
            });
        } catch (Exception e) {
            throw UncheckedException.unwrap(e, SrsException.class);
        }
    }

    private String getCode(String identifier) throws SrsException {
        String candidate = identifier.toLowerCase(Locale.ROOT);
        if (candidate.startsWith("http")) {
            Matcher matcher = HTTP_COMPOUND_PATTERN.matcher(identifier);
            return getCode(HTTP_PATTERN, matcher.matches() ? matcher.group(1) : identifier);
        } else if (candidate.startsWith("urn")) {
            return getCode(URN_PATTERN, identifier);
        } else if (candidate.startsWith("epsg")) {
            return getCode(EPSG_PATTERN, identifier);
        } else if (candidate.startsWith("ogc")) {
            return getCode(OGC_PATTERN, identifier);
        }

        throw new SrsException("Unknown SRS identifier schema '" + identifier + "'.");
    }

    private String getCode(Pattern pattern, String identifier) throws SrsException {
        Matcher matcher = pattern.matcher(identifier);
        if (matcher.matches()) {
            return matcher.group(1);
        }

        throw new SrsException("Unsupported SRS identifier '" + identifier + "'.");
    }

    private int parseCode(String code, String identifier) throws SrsException {
        if (code.equalsIgnoreCase("CRS84")) {
            return 4326;
        } else if (code.equalsIgnoreCase("CRS84h")) {
            return 4979;
        }

        try {
            return Integer.parseInt(code);
        } catch (NumberFormatException e) {
            throw new SrsException("Failed to parse '" + code + "' as SRS code from '" + identifier + "'", e);
        }
    }

    public AxisOrder getAxisOrder(String identifier) throws SrsException {
        int srid = parseSRID(identifier);
        String code = getCode(identifier);

        // EPSG defines the SRIDs used for CRS84 and CRS84h as latitude first
        return code.equalsIgnoreCase("CRS84") || code.equalsIgnoreCase("CRS84h")
                ? AxisOrder.EAST_NORTH
                : getAxisOrder(srid);
    }

    private AxisOrder getAxisOrder(int srid) {
        try {
            CoordinateSystem system = CRS.decode("EPSG:" + srid).getCoordinateSystem();
            if (system.getDimension() > 1) {
                // CRS.getAxisOrder ignores that axes can point south or west
                AxisDirection first = system.getAxis(0).getDirection();
                AxisDirection second = system.getAxis(1).getDirection();
                if (first == AxisDirection.EAST && second == AxisDirection.NORTH) {
                    return AxisOrder.EAST_NORTH;
                } else if (first == AxisDirection.NORTH && second == AxisDirection.EAST) {
                    return AxisOrder.NORTH_EAST;
                }
            }
        } catch (Exception e) {
            // GeoTools reports an unavailable EPSG database like an unknown code
            if (!isEpsgAvailable() && !epsgWarningLogged.getAndSet(true)) {
                logger.warn("Failed to unpack the EPSG database to the temporary directory. " +
                        "The axis order of coordinate reference systems is unknown.");
            }
        }

        return AxisOrder.UNKNOWN;
    }

    private boolean isEpsgAvailable() {
        try {
            CRS.decode("EPSG:4326");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public double convert(double value, SrsUnit fromUnit) throws SrsException {
        if (fromUnit != null) {
            CoordinateReferenceSystem crs = adapter.getDatabaseMetadata()
                    .getSpatialReference()
                    .getDefinition().orElse(null);
            if (crs != null && crs.getCoordinateSystem().getDimension() > 0) {
                try {
                    Unit<?> toUnit = crs.getCoordinateSystem().getAxis(0).getUnit();
                    return Units.getConverterToAny(fromUnit.getUnit(), toUnit).convert(value);
                } catch (Exception e) {
                    throw new SrsException("Failed to convert from the unit '" + fromUnit.getSymbol() + "' " +
                            "to the unit of the database SRS.", e);
                }
            } else {
                throw new SrsException("Failed to retrieve the unit of the database SRS.");
            }
        } else {
            return value;
        }
    }
}
