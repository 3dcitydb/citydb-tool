/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.common.Name;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Declarative whitelist for the per-feature attribute table. Each
 * {@link Mapping} produces ONE output column on the I3S / 3D Tiles
 * attribute table; the column's value is selected per feature by a CQL2
 * property reference — the same syntax, with the same name resolution,
 * as the property references of a {@code --filter} expression:
 * <pre>
 *   HEIGHT=con:height
 *   HEIGHT_UOM=con:height.con:value.core:uom
 *   STREET=bldg:address[core:city = 'Berlin'].core:street
 *   ROOF_COUNT=COUNT(core:boundary.con:RoofSurface)
 * </pre>
 * A path that yields several values for a feature writes all of them,
 * joined into one string, unless it is wrapped in {@code FIRST()},
 * {@code LAST()} or {@code COUNT()}.
 * <p>
 * What is shared with a filter is the syntax and the name resolution, not
 * everything:
 * <ul>
 *   <li>The aggregate wrappers are an extension. CQL2 has none, because a
 *       filter only asks whether some value matches, while a table cell
 *       must hold one value.</li>
 *   <li>Step predicates are a subset: no spatial, temporal, array or SQL
 *       predicates, no arithmetic, no {@code CASEI} / {@code ACCENTI}.</li>
 *   <li>Geometries and {@code core:envelope} are rejected, as is a path
 *       into an appearance or an implicit geometry. A path that ends on
 *       an appearance or implicit-geometry property is accepted but
 *       yields nothing and counts as zero: these have no representation
 *       in an attribute table.</li>
 *   <li>Only what is part of the exported feature can be reached. A
 *       relation that merely references another feature (such as
 *       {@code core:relatedTo} or the members of a city object group)
 *       yields no value, where a filter would join the referenced
 *       feature.</li>
 *   <li>Predicates are evaluated in memory, not by the database, and
 *       differ from a filter in a few places; see {@link PathPredicate}.</li>
 * </ul>
 * Driven by the {@code --attributes} CLI option or the {@code attributes}
 * list of the JSON config (both parsed by {@link AttributeProjectionParser}
 * via {@code VisFormatOptions.buildAttributeProjection}; the CLI wins when
 * both are given). Consumed per-feature by {@link AttributeEncoder}.
 * <p>
 * Immutable once built, so it is safely shared by the writer threads.
 */
public final class AttributeProjection {
    private final List<Mapping> mappings;

    AttributeProjection(List<Mapping> mappings) {
        this.mappings = List.copyOf(mappings);
    }

    /**
     * Parse the mapping tokens, one mapping per element, and resolve their
     * property paths against {@code schemaMapping}. Returns {@code null}
     * when {@code tokens} is empty so the caller can use {@code null} as
     * the "no projection installed" sentinel. See
     * {@link AttributeProjectionParser} for the grammar.
     *
     * @throws IllegalArgumentException if a token is malformed, a property
     *                                  path cannot be resolved, or
     *                                  {@code schemaMapping} is missing
     */
    public static AttributeProjection parse(List<String> tokens, SchemaMapping schemaMapping) {
        if (tokens == null || tokens.isEmpty()) {
            return null;
        }

        if (schemaMapping == null) {
            throw new IllegalArgumentException("attribute mappings can only be resolved against the schema " +
                    "mapping of a database, but none is available.");
        }

        return new AttributeProjection(AttributeProjectionParser.parse(tokens, new PathCompiler(schemaMapping)));
    }

    List<Mapping> mappings() {
        return mappings;
    }

    /**
     * Output column names in declaration order. Used by
     * {@link AttributeEncoder#finalizeFields} both to preserve the
     * user-typed column order in the attribute schema and to fire the
     * zero-match WARN at finalize time (declared but never populated).
     */
    public List<String> declaredOutputColumns() {
        List<String> names = new ArrayList<>(mappings.size());
        for (Mapping mapping : mappings) {
            names.add(mapping.outputColumn());
        }

        return names;
    }

    /**
     * One column on the attribute table.
     *
     * @param outputColumn the user-chosen column name
     * @param aggregate    how the values a path yields for one feature are
     *                     reduced to the single value of a table cell
     * @param paths        the property path compiled per feature type name;
     *                     a feature whose type is missing gets no value in
     *                     this column (the property does not exist for it)
     */
    record Mapping(String outputColumn, Aggregate aggregate, Map<Name, CompiledPath> paths) {
        Mapping {
            Objects.requireNonNull(outputColumn, "outputColumn");
            Objects.requireNonNull(aggregate, "aggregate");
            paths = Map.copyOf(paths);
        }
    }

    /**
     * Reduces the values a property path yields for one feature to the
     * single value of a table cell. A filter never needs this — it only
     * asks whether <em>some</em> value satisfies a comparison — but a table
     * cell holds one value. Written as a function around the path, e.g.
     * {@code COUNT(core:boundary)}.
     */
    enum Aggregate {
        /**
         * Every value (default when no aggregate is given), so that nothing
         * a feature has is dropped without the user asking for it. A single
         * value keeps its type; several are joined into a {@code "; "}
         * separated string — which turns a numeric column into a text
         * column as soon as one feature has more than one value. No value
         * when the path yields none.
         */
        ALL,
        /** First value. No value when the path yields none. */
        FIRST,
        /** Last value. No value when the path yields none. */
        LAST,
        /**
         * Number of objects or values the path yields, as a {@code Long}.
         * Zero is a value; unlike the others it also counts sub-features,
         * addresses and complex attributes, which have no value of their own.
         */
        COUNT
    }
}
