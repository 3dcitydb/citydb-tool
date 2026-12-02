/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.model.address.Address;
import org.citydb.model.appearance.Appearance;
import org.citydb.model.appearance.SurfaceData;
import org.citydb.model.appearance.SurfaceDataProperty;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citydb.model.property.AddressProperty;
import org.citydb.model.property.AppearanceProperty;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.FeatureProperty;
import org.citydb.model.property.GeometryProperty;
import org.citydb.model.property.ImplicitGeometryProperty;
import org.citydb.model.property.Property;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Walks a {@link CompiledPath} over the exported in-memory object model.
 * <p>
 * The schema mapping describes where a value lives in the database
 * (tables, joins, columns); the exporter has already turned those rows
 * into a tree of {@link Feature}, {@link Attribute} and {@link Address}
 * objects. A compiled step maps onto that tree as follows:
 * <ul>
 *   <li>a property stored in its own {@code PROPERTY} row is a child
 *       property, found by its qualified name;</li>
 *   <li>a feature or address property is followed to the object it holds
 *       inline. A feature property that only references its target is
 *       followed to a {@link FeatureReference}, of which only the object
 *       id can be read — the target is not part of this feature's export;
 *       an address property that only references its target yields
 *       nothing;</li>
 *   <li>an appearance property is followed to its appearance, and from
 *       there {@code app:surfaceData} to the surface data it holds;</li>
 *   <li>a geometry or implicit-geometry property is where the path stays:
 *       it can be counted and its LoD read, an implicit geometry's own
 *       columns and appearances are reached through it, and the geometry
 *       is never a value;</li>
 *   <li>a property stored as a column of the same row is read through
 *       {@link ColumnAccessor}.</li>
 * </ul>
 * Stateless and thread-safe.
 */
final class PathEvaluator {
    private static final Name SURFACE_DATA = Name.of("surfaceData", Namespaces.APPEARANCE);

    private PathEvaluator() {
    }

    /**
     * Stands in for a feature that a property only references. The feature
     * is not part of the export of this one; its object id is all the
     * reference tells.
     */
    record FeatureReference(String objectId) {
    }

    /**
     * The object a path has reached, plus the column selected on it (if any).
     */
    private record Row(Object source, String column) {
    }

    /**
     * Evaluate a path starting at {@code root} (the feature for a mapping;
     * the candidate object for an operand of a step predicate).
     * <p>
     * Each element of the result is either a scalar ({@link Long},
     * {@link Double}, {@link String}, {@link OffsetDateTime}) or — when
     * the path ends on something that has no single value, such as a
     * sub-feature, an address or a complex attribute — the object itself.
     * Such objects count for {@code COUNT} and {@code IS NULL} but never
     * compare equal to anything. Rows whose selected column is empty are
     * dropped.
     */
    static List<Object> evaluate(CompiledPath path, Object root) {
        List<Row> rows = List.of(new Row(root, null));
        for (CompiledPath.Step step : path.steps()) {
            if (rows.isEmpty()) {
                break;
            }

            List<Row> next = new ArrayList<>();
            for (Row row : rows) {
                List<Row> produced = apply(step, row);
                if (step.predicate() == null) {
                    next.addAll(produced);
                } else {
                    // The position counts within the objects produced for
                    // one parent; this is what INDEX() and [n] refer to.
                    for (int i = 0; i < produced.size(); i++) {
                        if (Boolean.TRUE.equals(step.predicate().test(produced.get(i).source(), i + 1))) {
                            next.add(produced.get(i));
                        }
                    }
                }
            }

            rows = next;
        }

        List<Object> values = new ArrayList<>(rows.size());
        for (Row row : rows) {
            Object value = valueOf(row, path.autoDetectValue());
            if (value != null) {
                values.add(value);
            }
        }

        return values;
    }

    /** True for the values that can be written to an attribute table cell. */
    static boolean isScalar(Object value) {
        return value instanceof Number
                || value instanceof String
                || value instanceof OffsetDateTime;
    }

    private static List<Row> apply(CompiledPath.Step step, Row row) {
        return switch (step.kind()) {
            case CHILD -> children(row.source(), step);
            case FEATURE_TYPE -> isOfType(row.source(), step.featureTypes())
                    ? List.of(row)
                    : List.of();
            case COLUMN -> List.of(new Row(row.source(), step.column()));
            case SELF -> List.of(row);
        };
    }

    /**
     * Whether a type filter keeps {@code source}. It is matched against
     * the feature type of a feature and the kind of a surface data object.
     * Nothing else has a type, so no type filter keeps it — except that
     * {@link CompiledPath#ANY_FEATURE} keeps a feature that is only
     * referenced.
     */
    private static boolean isOfType(Object source, Set<Name> types) {
        if (source instanceof Feature feature) {
            return types.isEmpty() || types.contains(feature.getFeatureType());
        } else if (source instanceof FeatureReference) {
            // Its type is not known, so only the filter for any feature.
            return types.isEmpty();
        } else if (source instanceof SurfaceData<?> surfaceData) {
            return types.contains(surfaceData.getName());
        } else {
            return false;
        }
    }

    private static List<Row> children(Object source, CompiledPath.Step step) {
        Name name = step.name();
        if (source instanceof Appearance appearance) {
            return SURFACE_DATA.equals(name) ? surfaceData(appearance, step) : List.of();
        }

        List<Property<?>> properties = new ArrayList<>();
        if (source instanceof ImplicitGeometryProperty implicitGeometry) {
            // The appearances of the prototype; there are none on a
            // property that only references its implicit geometry. They
            // are matched by local name: the schema mapping declares the
            // property as core:appearance, the exporter attaches it as
            // app:appearance, and an implicit geometry has no other child.
            implicitGeometry.getObject()
                    .filter(ImplicitGeometry::hasAppearances)
                    .ifPresent(object -> object.getAppearances().getAll().stream()
                            .filter(candidate -> name.getLocalName().equals(candidate.getName().getLocalName()))
                            .forEach(properties::add));
        } else if (source instanceof Feature feature) {
            properties.addAll(feature.getPropertiesIf(candidate -> name.equals(candidate.getName())));
        } else if (source instanceof Attribute attribute && attribute.hasProperties()) {
            for (Property<?> property : attribute.getProperties().getAll()) {
                if (name.equals(property.getName())) {
                    properties.add(property);
                }
            }
        }

        // The exporter attaches properties to their feature or attribute in
        // the iteration order of a hash map, not as they are stored. The first
        // value, LAST, ALL and a position ([n], INDEX()) all depend on that
        // order, and the CQL2 filters define it as ascending PROPERTY.id —
        // so restore it here. Properties that did not come from a database
        // carry no descriptor and keep the order they were added in.
        if (properties.size() > 1 && properties.stream().allMatch(p -> p.getDescriptor().isPresent())) {
            properties.sort(Comparator.comparingLong(p -> p.getDescriptor().get().getId()));
        }

        List<Row> rows = new ArrayList<>(properties.size());
        for (Property<?> property : properties) {
            addTarget(property, step, rows);
        }

        return rows;
    }

    /**
     * The surface data of an appearance, in the order the exporter read
     * them. They are held by the appearance itself rather than by named
     * properties; surface data that is only referenced yields nothing.
     */
    private static List<Row> surfaceData(Appearance appearance, CompiledPath.Step step) {
        if (!appearance.hasSurfaceData()) {
            return List.of();
        }

        List<Row> rows = new ArrayList<>();
        for (SurfaceDataProperty property : appearance.getSurfaceData()) {
            SurfaceData<?> target = property.getObject().orElse(null);
            if (target != null && (step.featureTypes() == null || isOfType(target, step.featureTypes()))) {
                rows.add(new Row(target, null));
            }
        }

        return rows;
    }

    private static void addTarget(Property<?> property, CompiledPath.Step step, List<Row> rows) {
        Object target = null;
        if (property instanceof Attribute attribute) {
            target = attribute;
        } else if (property instanceof FeatureProperty featureProperty) {
            target = featureProperty.getObject().orElse(null);
            if (target == null) {
                target = featureProperty.getReference().map(FeatureReference::new).orElse(null);
            }
        } else if (property instanceof AddressProperty addressProperty) {
            target = addressProperty.getObject().orElse(null);
        } else if (property instanceof AppearanceProperty appearanceProperty) {
            target = appearanceProperty.getObject();
        } else if (property instanceof GeometryProperty || property instanceof ImplicitGeometryProperty) {
            // The row holds columns of its own (the LoD), so the path stays
            // on the property; the columns of an implicit geometry are read
            // through it. The geometry itself is never a value.
            target = property;
        }

        // An address property that only references its target is skipped:
        // the target is not part of this feature's export.
        if (target == null) {
            return;
        }

        if (step.featureTypes() != null && !isOfType(target, step.featureTypes())) {
            return;
        }

        rows.add(new Row(target, null));
    }

    private static Object valueOf(Row row, boolean autoDetectValue) {
        Object source = row.source();
        if (row.column() != null) {
            return ColumnAccessor.read(source, row.column());
        }

        if (autoDetectValue && source instanceof Attribute attribute) {
            // A generic attribute without a type cast: take whichever value
            // it carries. One without any value (a generic attribute set)
            // still exists and is reported as the object itself.
            Object value = ColumnAccessor.detectValue(attribute);
            return value != null ? value : attribute;
        }

        return source;
    }
}
