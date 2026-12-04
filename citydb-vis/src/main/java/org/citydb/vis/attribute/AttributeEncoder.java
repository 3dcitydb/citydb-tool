/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.model.feature.Feature;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.Property;
import org.citydb.vis.model.AttrField;
import org.citydb.vis.model.AttrType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Format-agnostic attribute type detection and extraction.
 * <p>
 * Call {@link #trackFieldTypes} during the write phase, then
 * {@link #finalizeFields} during close. Thread-safe — uses concurrent
 * data structures.
 * <p>
 * The I3S writer subclasses this to add binary attribute-buffer encoding
 * and per-attribute statistics; the 3D Tiles writer uses this class
 * directly and encodes {@code EXT_structural_metadata} property tables
 * separately in the encoder layer.
 * <p>
 * An optional {@link AttributeProjection} replaces the default extraction
 * by a list of mappings, each selecting the value of one column by a
 * property path. Without a projection every top-level attribute is
 * exported (default behaviour).
 */
public class AttributeEncoder {
    private static final Logger logger = LoggerFactory.getLogger(AttributeEncoder.class);

    /**
     * The columns every attribute table starts with, written by the writers
     * themselves (see {@link #finalizeFields}). They are not available as
     * output column names of a mapping.
     */
    static final List<String> FIXED_FIELDS = List.of("featureType", "OID", "OBJECTID");

    private final ConcurrentHashMap<String, AttrType> trackedTypes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> trackedCounts = new ConcurrentHashMap<>();
    // Per output column, the number of features on which several numbers
    // were joined into a string; reported once the export is done.
    private final ConcurrentHashMap<String, AtomicLong> joinedNumbers = new ConcurrentHashMap<>();
    // Per output column, the number of features on which MIN, MAX, SUM or
    // AVG left out values that are not numbers; reported the same way.
    private final ConcurrentHashMap<String, AtomicLong> skippedNonNumbers = new ConcurrentHashMap<>();

    // Set once while the writer is constructed, read by the writer threads.
    private volatile AttributeProjection projection;

    /**
     * Install the projection. May be called at most once, before any
     * feature is written. {@code null} means no projection: every top-level
     * attribute is extracted.
     */
    public void setProjection(AttributeProjection projection) {
        this.projection = projection;
    }

    /**
     * Track attribute field types incrementally during the write phase.
     * Thread-safe — can be called concurrently from multiple writer threads.
     */
    public void trackFieldTypes(Map<String, Object> attributes) {
        for (Map.Entry<String, Object> entry : attributes.entrySet()) {
            String name = entry.getKey();
            AttrType valueType = classifyType(entry.getValue());
            trackedTypes.merge(name, valueType, AttributeEncoder::promoteType);
            trackedCounts.computeIfAbsent(name, k -> new AtomicLong(0)).incrementAndGet();
        }
    }

    /**
     * Finalize attribute fields from incrementally tracked types.
     * Must be called after all features have been processed.
     * <p>
     * Order: {@code featureType} first (most informative for popups),
     * then the two fixed identifier fields ({@code OID}, {@code OBJECTID}),
     * then user attributes. With a projection installed, user attributes
     * follow the projection's declared mapping order so the schema mirrors
     * the user-typed column sequence, and every declared column is a field
     * even if no feature had a value for it (see {@link #emptyColumnType}).
     * Without a projection, alphabetical (ConcurrentHashMap iteration order
     * is unspecified — we want reproducible output across runs).
     *
     * @param totalFeatures total number of features processed
     * @return ordered list of attribute fields with final types
     */
    public List<AttrField> finalizeFields(long totalFeatures) {
        Map<String, AttrType> result = new LinkedHashMap<>();
        // featureType: what kind of city object was picked. First so that
        // popup-style viewers (Cesium info-box, ArcGIS pop-up) lead with
        // the most informative field.
        result.put("featureType", AttrType.STRING);
        // OID: Esri integer OID (esriFieldTypeOID / Oid32). Value =
        // sequential feature counter from VisWriter.featureIdCounter.
        // Used by ArcGIS Pro for single-feature picking.
        result.put("OID", AttrType.OID);
        // OBJECTID: the CityGML gml:id string (e.g., "DEBY_LOD2_4865511").
        // Matches the identifier users see in Cesium's picking popup, so
        // ArcGIS and Cesium both surface the same human-readable value.
        result.put("OBJECTID", AttrType.STRING);

        List<String> userOrder;
        if (projection != null) {
            userOrder = projection.declaredOutputColumns();
        } else {
            userOrder = new ArrayList<>(new TreeMap<>(trackedTypes).keySet());
        }
        for (String name : userOrder) {
            // A numeric aggregate over a property that holds text computes
            // from fewer values than the user sees in the data, or from
            // none at all. The count is not set against totalFeatures: it
            // includes features that had no geometry to export, which
            // totalFeatures does not.
            long skipped = getSkippedNonNumbers(name);
            AttrType type = trackedTypes.get(name);
            if (skipped > 0) {
                logger.warn("Mapping output column '{}' had values that are not numbers on {} features. " +
                        "MIN(), MAX(), SUM() and AVG() leave them out and compute from the numbers only; a " +
                        "number stored as text is not converted.{}",
                        name, skipped, type == null ? " No feature had a number, so the column is exported empty." : "");
            }

            if (type == null) {
                // Declared in the projection but no feature populated it.
                // The column is exported all the same, so the attribute table
                // has the columns the user declared whatever the data holds:
                // a style or a pop-up that names the column keeps working.
                // Both writers store a missing value per feature, as they do
                // for a feature that lacks a value in a populated column.
                type = emptyColumnType(name);
                if (skipped == 0) {
                    // Not after the warning above, which already explains the
                    // empty column; this one would blame the data or the
                    // spelling of the path instead. A misspelt name with a
                    // namespace prefix was already rejected when the
                    // projection was built, so what remains is a property
                    // that is empty in this dataset, or an unprefixed name
                    // that matched nothing and was taken as a generic
                    // attribute.
                    logger.warn("Mapping output column '{}' produced no value on any of {} features and is " +
                            "exported empty. Either the property is empty throughout the dataset, or a name " +
                            "without namespace prefix in its path is misspelt and was taken as a generic " +
                            "attribute.",
                            name, totalFeatures);
                }
            }
            if (type == AttrType.INT) {
                long count = trackedCounts.getOrDefault(name, new AtomicLong(0)).get();
                if (count < totalFeatures) {
                    type = AttrType.DOUBLE; // promote: NaN represents missing values
                }
            }
            result.put(name, type);

            // Joining is the default for a path with several values, so a
            // single feature with two heights turns the whole HEIGHT column
            // into text. Say so: the cause is in the data, and what the user
            // sees is styling or filtering by that column no longer working.
            long joined = getJoinedNumbers(name);
            if (joined > 0) {
                logger.warn("Mapping output column '{}' has several numeric values on {} of {} features. " +
                        "They were joined, so the column is exported as text. Wrap the property path in " +
                        "FIRST(), LAST(), MIN(), MAX(), SUM() or AVG() to keep one value per feature and a " +
                        "numeric column.",
                        name, joined, totalFeatures);
            }
        }

        List<AttrField> fields = new ArrayList<>();
        result.forEach((name, type) -> fields.add(new AttrField(name, type)));
        return fields;
    }

    /**
     * The type of a declared column no feature had a value for. There is no
     * value to take it from, so the aggregate decides: one that always
     * yields a number makes a {@code DOUBLE} column (not {@code INT}, which
     * has no way to mark a missing value), any other a {@code STRING}
     * column, the type every value can be written as.
     */
    private AttrType emptyColumnType(String outputColumn) {
        for (AttributeProjection.Mapping mapping : projection.mappings()) {
            if (mapping.outputColumn().equals(outputColumn)) {
                return switch (mapping.aggregate()) {
                    case COUNT, MIN, MAX, SUM, AVG -> AttrType.DOUBLE;
                    case ALL, FIRST, LAST -> AttrType.STRING;
                };
            }
        }

        return AttrType.STRING;
    }

    // ---- Attribute extraction ----

    /**
     * Extract typed values from a feature. With a projection installed,
     * iterate its mappings and pull one value per mapping. Without a
     * projection, emit every top-level attribute (default behaviour).
     */
    public Map<String, Object> extractAttributes(Feature feature) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (projection != null) {
            for (AttributeProjection.Mapping mapping : projection.mappings()) {
                Object value = evaluate(feature, mapping);
                if (value != null) {
                    result.put(mapping.outputColumn(), value);
                }
            }
            return result;
        }
        if (feature.hasAttributes()) {
            for (Attribute attr : feature.getAttributes().getAll()) {
                String name = attr.getName().getLocalName();
                Object value = getAttributeValue(attr);
                if (value != null) {
                    result.put(name, value);
                }
            }
        }
        return result;
    }

    /**
     * Evaluate one mapping for a feature: walk the property path compiled
     * for the feature's type and reduce what it yields to a single cell
     * value. A feature type the path does not resolve for (the property
     * does not exist there) gets no value — not even for {@code COUNT},
     * where zero would wrongly claim the property was looked at.
     */
    private Object evaluate(Feature feature, AttributeProjection.Mapping mapping) {
        CompiledPath path = mapping.paths().get(feature.getFeatureType());
        if (path == null) {
            return null;
        }

        // Everything but COUNT needs values that fit a table cell. A path
        // ending on a sub-feature, an address or a complex attribute yields
        // objects instead, which have no cell representation. Such a path
        // is only accepted outside COUNT if it ends on a value for some
        // other feature type.
        List<Object> values = PathEvaluator.evaluate(path, feature);
        List<Object> cells = new ArrayList<>(values.size());
        for (Object value : values) {
            if (PathEvaluator.isScalar(value)) {
                cells.add(toCellValue(value));
            }
        }

        return switch (mapping.aggregate()) {
            // COUNT always produces a value (0 included) — required so
            // "how many X did this feature have?" yields a real number
            // rather than dropping the column entirely. It counts whatever
            // the path ends on, including sub-features and addresses.
            case COUNT -> (long) values.size();
            case FIRST -> cells.isEmpty() ? null : cells.get(0);
            case LAST -> cells.isEmpty() ? null : cells.get(cells.size() - 1);
            case ALL -> joinCells(cells, mapping.outputColumn());
            case MIN, MAX, SUM, AVG -> computeNumbers(mapping.aggregate(), cells, mapping.outputColumn());
        };
    }

    /**
     * A numeric aggregate over the numbers among {@code cells}. Values that
     * are not numbers are left out and the feature is counted, so the
     * export can say that a column was computed from part of the values
     * only. No value when no number remains: an empty sum is not zero, as
     * zero would claim there was something to add up.
     */
    private Object computeNumbers(AttributeProjection.Aggregate aggregate, List<Object> cells, String outputColumn) {
        List<Number> numbers = new ArrayList<>(cells.size());
        for (Object cell : cells) {
            if (cell instanceof Number number) {
                numbers.add(number);
            }
        }

        if (numbers.size() < cells.size()) {
            skippedNonNumbers.computeIfAbsent(outputColumn, k -> new AtomicLong()).incrementAndGet();
        }

        if (numbers.isEmpty()) {
            return null;
        }

        return switch (aggregate) {
            case MIN -> Collections.min(numbers, AttributeEncoder::compareNumbers);
            case MAX -> Collections.max(numbers, AttributeEncoder::compareNumbers);
            case SUM -> sum(numbers);
            case AVG -> {
                double total = 0;
                for (Number number : numbers) {
                    total += number.doubleValue();
                }

                yield total / numbers.size();
            }
            default -> throw new IllegalStateException("Not a numeric aggregate: " + aggregate);
        };
    }

    // Two integers are compared exactly; a double cannot tell longs beyond
    // 2^53 apart.
    private static int compareNumbers(Number a, Number b) {
        return a instanceof Long x && b instanceof Long y
                ? Long.compare(x, y)
                : Double.compare(a.doubleValue(), b.doubleValue());
    }

    // Integers add up to an integer so the column stays an integer column;
    // a sum that overflows a long, or any floating point number among the
    // values, makes it a double.
    private static Number sum(List<Number> numbers) {
        long integers = 0;
        boolean exact = true;
        double total = 0;
        for (Number number : numbers) {
            total += number.doubleValue();
            if (exact && number instanceof Long value) {
                try {
                    integers = Math.addExact(integers, value);
                } catch (ArithmeticException e) {
                    exact = false;
                }
            } else {
                exact = false;
            }
        }

        // The casts keep the two results apart: without them the conditional
        // would promote the long to a double.
        return exact ? (Number) integers : (Number) total;
    }

    /**
     * All values of a cell: none is no value, a single one keeps its type
     * (so a column of single numbers stays numeric), several are joined
     * into one string.
     */
    private Object joinCells(List<Object> cells, String outputColumn) {
        if (cells.size() <= 1) {
            return cells.isEmpty() ? null : cells.get(0);
        }

        if (cells.stream().allMatch(Number.class::isInstance)) {
            joinedNumbers.computeIfAbsent(outputColumn, k -> new AtomicLong()).incrementAndGet();
        }

        return cells.stream()
                .map(Object::toString)
                .collect(Collectors.joining(ColumnAccessor.VALUE_SEPARATOR));
    }

    /**
     * The number of features on which a numeric aggregate left out values
     * that are not numbers for {@code outputColumn}.
     */
    long getSkippedNonNumbers(String outputColumn) {
        AtomicLong count = skippedNonNumbers.get(outputColumn);
        return count != null ? count.get() : 0;
    }

    /** The number of features on which several numbers were joined for {@code outputColumn}. */
    long getJoinedNumbers(String outputColumn) {
        AtomicLong count = joinedNumbers.get(outputColumn);
        return count != null ? count.get() : 0;
    }

    /**
     * Map a value onto the three cell types of the attribute table:
     * integers and floating point numbers keep their type, everything else
     * (strings, timestamps as ISO-8601) becomes a string.
     */
    private static Object toCellValue(Object value) {
        return value instanceof Number ? value : value.toString();
    }

    // ---- Internal helpers ----

    private static AttrType classifyType(Object value) {
        if (value instanceof Long l) {
            // INT maps to Int32. Long values outside that range would be
            // silently truncated, so promote to DOUBLE (Float64 covers all
            // safe-integer longs up to 2^53 exactly).
            return (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE)
                    ? AttrType.INT : AttrType.DOUBLE;
        }
        if (value instanceof Double) return AttrType.DOUBLE;
        return AttrType.STRING;
    }

    /**
     * The value of a top-level attribute when no projection is installed:
     * whichever value the attribute stores, or — for a complex attribute
     * without a value of its own — that of a child attribute called
     * {@code value} (which is how e.g. {@code con:height} carries its
     * number).
     */
    private static Object getAttributeValue(Attribute attr) {
        Object value = ColumnAccessor.detectValue(attr);
        if (value != null) {
            return toCellValue(value);
        }
        if (attr.hasProperties()) {
            for (Property<?> prop : attr.getProperties().getAll()) {
                if (prop instanceof Attribute sub && "value".equals(sub.getName().getLocalName())) {
                    Object val = getAttributeValue(sub);
                    if (val != null) {
                        return val;
                    }
                }
            }
        }
        return null;
    }

    private static AttrType promoteType(AttrType a, AttrType b) {
        if (a == b) return a;
        if (a == AttrType.STRING || b == AttrType.STRING) return AttrType.STRING;
        return AttrType.DOUBLE;
    }
}
