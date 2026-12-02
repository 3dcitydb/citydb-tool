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
    CompiledPath {
        Objects.requireNonNull(steps, "steps");
        steps = List.copyOf(steps);
    }

    enum Kind {
        /**
         * Descend to the child properties called {@link Step#name}. Feature
         * and address properties are followed to the object they hold
         * inline, so the next step sees the feature or address itself.
         * {@link Step#featureTypes}, when set, keeps only child features of
         * these types.
         */
        CHILD,
        /** Keep the current object only if it is a feature of one of {@link Step#featureTypes}. */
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
