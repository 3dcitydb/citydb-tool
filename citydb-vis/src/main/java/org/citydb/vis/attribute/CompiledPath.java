/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.model.common.Name;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A property path resolved against one feature type and reduced to plain
 * data, ready to be walked over the exported in-memory object model by
 * {@link PathEvaluator}.
 * <p>
 * {@link PathCompiler} produces it from the schema path of a CQL2 property
 * reference. Keeping the compiled form free of schema-mapping types is
 * deliberate: the evaluator needs no database, so its behaviour can be
 * pinned by unit tests that assemble steps by hand.
 *
 * @param steps           the steps to apply in order, starting from the object the
 *                        path is evaluated on (the feature for a mapping, the
 *                        candidate object for an operand of a step predicate)
 * @param autoDetectValue {@code true} when the path ends on a generic attribute
 *                        without a type cast; the stored type is then taken from
 *                        whichever value the attribute actually carries
 */
record CompiledPath(List<Step> steps, boolean autoDetectValue) {
    /**
     * The type filter that keeps every feature, including one that is only
     * referenced and whose type is therefore not known.
     */
    static final Set<Name> ANY_FEATURE = Set.of();

    CompiledPath {
        Objects.requireNonNull(steps, "steps");
        steps = List.copyOf(steps);
    }

    /**
     * Whether the path ends on a value that can be written to a table
     * cell: a column, or a generic attribute whose value is detected.
     * Otherwise it ends on objects (sub-features, addresses, appearances,
     * geometry properties, complex attributes), which can only be counted.
     */
    boolean yieldsValue() {
        if (autoDetectValue) {
            return true;
        }

        // A predicate written on a column step follows it as a step of
        // its own.
        for (int i = steps.size() - 1; i >= 0; i--) {
            if (steps.get(i).kind() != Kind.SELF) {
                return steps.get(i).kind() == Kind.COLUMN;
            }
        }

        return false;
    }

    enum Kind {
        /**
         * Descend to the child properties called {@link Step#name}. Feature
         * and address properties are followed to the object they hold
         * inline, so the next step sees the feature or address itself.
         * An appearance property is followed to its appearance; geometry
         * and implicit-geometry properties are kept as they are.
         * {@link Step#featureTypes}, when set, keeps only child features,
         * or surface data, of these types. A feature that is only
         * referenced has no known type and passes no filter but
         * {@link #ANY_FEATURE}.
         */
        CHILD,
        /**
         * Keep the current object only if it is a feature, or a surface
         * data object, of one of {@link Step#featureTypes}.
         */
        FEATURE_TYPE,
        /**
         * Select {@link Step#column} on the current object. The object stays
         * the same, so a later column step simply re-selects (this is how
         * {@code con:height.con:value.core:uom} reaches the unit stored next
         * to the number).
         */
        COLUMN,
        /** Keep the current object; exists only to carry a predicate. */
        SELF
    }

    /**
     * One step of a compiled path. Which components are meaningful depends
     * on {@code kind}; the rest are {@code null}. {@code predicate}
     * (nullable) filters the objects this step produces. The position
     * passed to it counts from 1 within the objects produced for one
     * parent, which is what {@code INDEX()} and the {@code [n]} shorthand
     * refer to.
     */
    record Step(Kind kind, Name name, Set<Name> featureTypes, String column, PathPredicate predicate) {
        static Step child(Name name, Set<Name> featureTypes, PathPredicate predicate) {
            return new Step(Kind.CHILD, Objects.requireNonNull(name, "name"), featureTypes, null, predicate);
        }

        static Step featureType(Set<Name> featureTypes, PathPredicate predicate) {
            return new Step(Kind.FEATURE_TYPE, null, Objects.requireNonNull(featureTypes, "featureTypes"),
                    null, predicate);
        }

        static Step column(String column) {
            return new Step(Kind.COLUMN, null, null, Objects.requireNonNull(column, "column"), null);
        }

        static Step self(PathPredicate predicate) {
            return new Step(Kind.SELF, null, null, null, Objects.requireNonNull(predicate, "predicate"));
        }
    }
}
