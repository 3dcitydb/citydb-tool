/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.schema;

import org.citydb.database.schema.SimpleType;

import java.util.List;
import java.util.Optional;

public record TypeDescription(
        String name,
        Kind kind,
        Optional<Integer> objectClassId,
        Optional<String> description,
        boolean isAbstract,
        boolean isTopLevel,
        Optional<SimpleType> valueType,
        Optional<SimpleType> arrayType,
        Optional<String> valueProperty,
        Optional<String> superType,
        List<String> subTypes,
        List<PropertyDescription> properties) {

    public enum Kind {
        FEATURE_TYPE,
        DATA_TYPE
    }
}
