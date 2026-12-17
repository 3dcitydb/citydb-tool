/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.schema;

import org.citydb.database.schema.RelationType;
import org.citydb.database.schema.SimpleType;

import java.util.List;
import java.util.Optional;

public record PropertyDescription(
        String name,
        String declaredIn,
        Optional<String> description,
        Optional<String> type,
        Optional<String> target,
        Optional<RelationType> relationType,
        Optional<SimpleType> valueType,
        Optional<SimpleType> arrayType,
        Optional<Multiplicity> multiplicity,
        List<PropertyDescription> properties) {

    public record Multiplicity(int minOccurs, int maxOccurs) {
        public static final int UNBOUNDED = Integer.MAX_VALUE;

        public boolean isUnbounded() {
            return maxOccurs == UNBOUNDED;
        }
    }
}
